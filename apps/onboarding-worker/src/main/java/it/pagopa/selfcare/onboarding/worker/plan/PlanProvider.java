package it.pagopa.selfcare.onboarding.worker.plan;

import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.worker.client.WorkflowBinding;
import it.pagopa.selfcare.onboarding.worker.client.WorkflowDefinitionApi;
import it.pagopa.selfcare.onboarding.worker.engine.PermanentFailureException;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.PinnedPlan;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionValidator;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.PlanSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.eclipse.microprofile.rest.client.inject.RestClient;

/** Finds the plan assigned to an onboarding. Another version is never used in its place. */
@ApplicationScoped
public class PlanProvider {

  private static final int MAX_CACHED_DEFINITIONS = 500;

  private final WorkflowDefinitionApi definitionApi;

  /** Published versions never change, so they do not expire. */
  private final Map<String, WorkflowDefinition> definitions = new ConcurrentHashMap<>();

  public PlanProvider(@RestClient WorkflowDefinitionApi definitionApi) {
    this.definitionApi = definitionApi;
  }

  public WorkflowDefinition load(OnboardingRecord onboarding) {
    WorkflowFamily family = WorkflowFamily.valueOf(onboarding.workflowType());
    if (onboarding.planSource() == null
        || onboarding.definitionId() == null
        || onboarding.definitionVersion() == null) {
      throw new PermanentFailureException("The onboarding has no plan");
    }
    return switch (PlanSource.valueOf(onboarding.planSource())) {
      case JAVA -> javaPlan(family, onboarding);
      case DECLARATIVE -> definition(family, onboarding);
    };
  }

  /** Plan for a new onboarding: the active binding of its product, or the plan in the code. */
  public PinnedPlan pin(String productId, WorkflowType workflowType) {
    WorkflowBinding binding = binding(productId, workflowType);
    if (binding == null) {
      WorkflowFamily family = WorkflowFamily.valueOf(workflowType.name());
      return new PinnedPlan(
          PlanSource.JAVA.name(),
          JavaWorkflowPlans.definitionId(family),
          JavaWorkflowPlans.VERSION);
    }
    return new PinnedPlan(
        PlanSource.DECLARATIVE.name(), binding.definitionId(), binding.definitionVersion());
  }

  private WorkflowBinding binding(String productId, WorkflowType workflowType) {
    try {
      return definitionApi.getWorkflowBinding(productId, workflowType.name());
    } catch (WebApplicationException exception) {
      if (exception.getResponse().getStatus() == Response.Status.NOT_FOUND.getStatusCode()) {
        return null;
      }
      throw exception;
    }
  }

  private static WorkflowDefinition javaPlan(WorkflowFamily family, OnboardingRecord onboarding) {
    if (!JavaWorkflowPlans.definitionId(family).equals(onboarding.definitionId())
        || JavaWorkflowPlans.VERSION != onboarding.definitionVersion()) {
      // Another revision of the worker may know it, for example during a deployment.
      throw new IllegalStateException("This worker does not have the plan of the onboarding");
    }
    return JavaWorkflowPlans.plan(TenantContext.requiredTenant(), family);
  }

  private WorkflowDefinition definition(WorkflowFamily family, OnboardingRecord onboarding) {
    String documentId =
        WorkflowDefinition.documentId(
            TenantContext.requiredTenant(),
            onboarding.definitionId(),
            onboarding.definitionVersion());
    WorkflowDefinition definition = definitions.get(documentId);
    if (definition == null) {
      definition =
          WorkflowDefinitionJson.read(
              definitionApi.getWorkflowDefinition(
                  onboarding.definitionId(), onboarding.definitionVersion()));
      check(definition, documentId);
      if (definitions.size() >= MAX_CACHED_DEFINITIONS) {
        definitions.clear();
      }
      definitions.put(documentId, definition);
    }
    if (definition.workflowType() != family) {
      throw new PermanentFailureException("The definition belongs to another workflow type");
    }
    return definition;
  }

  /** The rules are checked again here: product may run a different version of them. */
  private static void check(WorkflowDefinition definition, String documentId) {
    if (!documentId.equals(definition.documentId())) {
      throw new PermanentFailureException("Not the definition that was requested");
    }
    List<String> violations = WorkflowDefinitionValidator.validate(definition);
    if (!violations.isEmpty()) {
      throw new PermanentFailureException("The definition is not valid: " + violations.size());
    }
  }
}
