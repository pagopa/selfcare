package it.pagopa.selfcare.onboarding.worker.plan;

import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingRepositoryService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.PinnedPlan;
import it.pagopa.selfcare.onboarding.worker.execution.PlannedStep;
import it.pagopa.selfcare.onboarding.worker.execution.PlannedTransition;
import it.pagopa.selfcare.onboarding.worker.execution.SigningInputs;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.StepCondition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.definition.WorkflowStep;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.plan.TransitionResolver;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

/** Chooses the transition of a command and evaluates the conditions of its steps, once. */
@ApplicationScoped
@RequiredArgsConstructor
public class TransitionSelector {

  /** The onboarding is already rejected: only the email is left, and no definition changes it. */
  private static final PlannedTransition REJECTION =
      new PlannedTransition(
          -1, null, null, null, null, List.of(PlannedStep.of(StepCode.SEND_REJECTION_MAIL)));

  private final PlanProvider plans;
  private final OnboardingRepositoryService onboardings;
  private final DocumentService documentService;
  private final ProductService productService;

  public record Choice(PinnedPlan plan, PlannedTransition transition) {}

  public Choice select(Execution execution, OnboardingRecord onboardingRecord) {
    Optional<WorkflowEvent> event = CommandEvent.valueOf(execution.event()).definitionEvent();
    if (event.isEmpty()) {
      return new Choice(null, REJECTION);
    }
    WorkflowDefinition definition = plans.load(onboardingRecord);
    Onboarding onboarding =
        onboardings
            .findById(execution.onboardingId())
            .orElseThrow(() -> new ResourceNotFoundException("Onboarding not found"));
    if (event.get() == WorkflowEvent.APPROVAL_RECORDED
        && StringUtils.isBlank(onboarding.getProcessedByUserUid())) {
      throw new IllegalStateException("The approval has no author");
    }
    AtomicReference<SigningInputs> signingInputs = new AtomicReference<>();
    TransitionResolver.Selection selection =
        TransitionResolver.resolve(
            definition,
            WorkflowStatus.valueOf(onboardingRecord.status()),
            event.get(),
            () -> {
              signingInputs.set(signingInputs(onboarding));
              return signingInputs.get().decide();
            });
    PlannedTransition transition =
        new PlannedTransition(
            selection.index(),
            selection.transition().from(),
            selection.transition().to(),
            selection.outcome(),
            signingInputs.get(),
            selection.transition().steps().stream()
                .map(step -> planned(step, onboarding))
                .toList());
    return new Choice(
        new PinnedPlan(
            onboardingRecord.planSource(),
            onboardingRecord.definitionId(),
            onboardingRecord.definitionVersion()),
        transition);
  }

  private SigningInputs signingInputs(Onboarding onboarding) {
    DocumentResponse document = documentService.getDocumentByOnboardingId(onboarding.getId());
    ProductResponse product = productService.getValidProduct(onboarding.getProductId());
    int requiredSignatures =
        Optional.ofNullable(product.getSigningConfiguration())
            .map(SigningConfiguration::getRequiredSignatures)
            .orElse(1);
    int managingInstitutions =
        product.getManagingInstitutions() == null ? 0 : product.getManagingInstitutions().size();
    return new SigningInputs(
        Optional.ofNullable(document.getSigningStep()).orElse(1),
        requiredSignatures,
        managingInstitutions);
  }

  private static PlannedStep planned(WorkflowStep step, Onboarding onboarding) {
    return new PlannedStep(
        step.step(), step.when() == null || applies(step.when(), onboarding), step.continuesOnFailure());
  }

  private static boolean applies(StepCondition condition, Onboarding onboarding) {
    return switch (condition) {
      case INSTITUTION_IS_NOT_PG ->
          onboarding.getInstitution().getInstitutionType() != InstitutionType.PG;
      case IMPORT_MAIL_REQUESTED -> Boolean.TRUE.equals(onboarding.getSendMailForImport());
    };
  }
}
