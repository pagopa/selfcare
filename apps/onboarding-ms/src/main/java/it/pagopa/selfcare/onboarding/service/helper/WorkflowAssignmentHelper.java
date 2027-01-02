package it.pagopa.selfcare.onboarding.service.helper;

import io.quarkus.runtime.Startup;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.PlanSource;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.openapi.quarkus.product_json.model.WorkflowBindingResponse;

/**
 * Chooses, once and for all, the engine and the workflow version of a new onboarding. An
 * onboarding that is not assigned to the worker keeps no marker and stays on Durable Functions.
 */
@Slf4j
@Startup
@ApplicationScoped
public class WorkflowAssignmentHelper {

  private final boolean workerEnabled;
  private final List<Assignment> assignments;
  private final TenantContext tenantContext;
  private final ProductService productService;
  private final WorkflowCommandHelper commandHelper;

  public WorkflowAssignmentHelper(
      @ConfigProperty(name = "onboarding.orchestration.enabled") boolean orchestrationEnabled,
      @ConfigProperty(name = "onboarding-ms.workflow.worker.enabled") boolean workerEnabled,
      @ConfigProperty(name = "onboarding-ms.workflow.worker.assignments")
          Optional<List<String>> assignments,
      TenantContext tenantContext,
      ProductService productService,
      WorkflowCommandHelper commandHelper) {
    this.workerEnabled = orchestrationEnabled && workerEnabled;
    this.assignments =
        assignments.orElse(List.of()).stream()
            .map(String::trim)
            .filter(value -> !value.isEmpty())
            .map(Assignment::parse)
            .toList();
    this.tenantContext = tenantContext;
    this.productService = productService;
    this.commandHelper = commandHelper;
    if (this.workerEnabled) {
      log.info("New onboardings assigned to the workflow worker: {}", this.assignments);
    }
  }

  /** Assigns a new onboarding, before it is saved, with the binding returned by its admission. */
  public Uni<Void> assign(
      Onboarding onboarding, WorkflowBindingResponse binding, CommandState commandState) {
    findFamily(onboarding).ifPresent(family -> assign(onboarding, family, binding, commandState));
    return Uni.createFrom().voidItem();
  }

  /** Assigns a new onboarding created without an admission: the binding is read from product. */
  public Uni<Void> assign(Onboarding onboarding) {
    return findFamily(onboarding)
        .map(
            family ->
                productService
                    .getWorkflowBinding(onboarding.getProductId(), family.name())
                    .invoke(
                        binding -> assign(onboarding, family, binding, CommandState.READY))
                    .replaceWithVoid())
        .orElseGet(() -> Uni.createFrom().voidItem());
  }

  private void assign(
      Onboarding onboarding,
      WorkflowFamily family,
      WorkflowBindingResponse binding,
      CommandState commandState) {
    onboarding.setEngine(WorkflowEngine.WORKER.name());
    onboarding.setRevision(0L);
    if (binding == null) {
      onboarding.setPlanSource(PlanSource.JAVA.name());
      onboarding.setDefinitionId(JavaWorkflowPlans.definitionId(family));
      onboarding.setDefinitionVersion(JavaWorkflowPlans.VERSION);
    } else {
      onboarding.setPlanSource(PlanSource.DECLARATIVE.name());
      onboarding.setDefinitionId(binding.getDefinitionId());
      onboarding.setDefinitionVersion(binding.getDefinitionVersion());
    }
    commandHelper.recordFirstCommand(onboarding, commandState);
    log.info(
        "Onboarding {} assigned to the worker: planSource={}, definitionId={}, definitionVersion={}",
        onboarding.getId(),
        onboarding.getPlanSource(),
        onboarding.getDefinitionId(),
        onboarding.getDefinitionVersion());
  }

  /** Empty when the onboarding stays on Durable Functions. */
  private Optional<WorkflowFamily> findFamily(Onboarding onboarding) {
    if (!workerEnabled || onboarding.getWorkflowType() == null) {
      return Optional.empty();
    }
    String tenantId = tenantContext.requiredTenantId();
    String workflowType = onboarding.getWorkflowType().name();
    return Stream.of(WorkflowFamily.values())
        .filter(family -> family.name().equals(workflowType))
        .filter(
            family ->
                assignments.stream()
                    .anyMatch(
                        assignment ->
                            assignment.matches(
                                tenantId, onboarding.getProductId(), workflowType)))
        .findFirst();
  }

  /** One {@code tenant:product:workflowType} entry. {@code *} matches every value. */
  private record Assignment(String tenantId, String productId, String workflowType) {

    private static final String ANY = "*";

    static Assignment parse(String value) {
      String[] parts = value.split(":", -1);
      if (parts.length != 3 || Stream.of(parts).anyMatch(String::isBlank)) {
        throw new IllegalArgumentException(
            "Invalid worker assignment '" + value + "': expected tenant:product:workflowType");
      }
      String workflowType = parts[2].trim();
      if (!ANY.equals(workflowType)) {
        WorkflowFamily.valueOf(workflowType);
      }
      return new Assignment(parts[0].trim(), parts[1].trim(), workflowType);
    }

    boolean matches(String tenantId, String productId, String workflowType) {
      return (ANY.equals(this.tenantId) || this.tenantId.equalsIgnoreCase(tenantId))
          && (ANY.equals(this.productId) || this.productId.equals(productId))
          && (ANY.equals(this.workflowType) || this.workflowType.equals(workflowType));
    }
  }
}
