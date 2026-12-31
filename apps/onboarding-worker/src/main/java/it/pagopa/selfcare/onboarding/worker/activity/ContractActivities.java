package it.pagopa.selfcare.onboarding.worker.activity;

import static it.pagopa.selfcare.workflow.definition.StepCode.BUILD_ATTACHMENTS;
import static it.pagopa.selfcare.workflow.definition.StepCode.BUILD_CONTRACT;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_AGGREGATES_CSV;
import static it.pagopa.selfcare.workflow.definition.StepCode.SAVE_TOKEN_WITH_CONTRACT;

import it.pagopa.selfcare.onboarding.dto.AttachmentTemplate;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingAttachment;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.service.ContractService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.utils.InstitutionUtils;
import it.pagopa.selfcare.onboarding.utils.ProductConfigUtils;
import it.pagopa.selfcare.workflow.definition.StepCode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.openapi.quarkus.product_json.model.OnboardingType;
import org.openapi.quarkus.product_json.model.ProductResponse;

/** Documents: contract, attachments and list of the aggregates. */
@ApplicationScoped
@RequiredArgsConstructor
public class ContractActivities implements ActivityGroup {

  private final OnboardingService onboardingService;
  private final ContractService contractService;
  private final DocumentService documentService;
  private final ProductService productService;

  @Override
  public Map<StepCode, StepHandler> handlers() {
    return Map.of(
        BUILD_CONTRACT, this::buildContract,
        SAVE_TOKEN_WITH_CONTRACT, this::saveTokenWithContract,
        BUILD_ATTACHMENTS, this::buildAttachments,
        CREATE_AGGREGATES_CSV, this::createAggregatesCsv);
  }

  private StepOutcome buildContract(StepContext context) {
    onboardingService.createContract(WorkflowObjects.of(context.loadOnboarding()));
    return StepOutcome.completed();
  }

  private StepOutcome saveTokenWithContract(StepContext context) {
    onboardingService.saveTokenWithContract(WorkflowObjects.of(context.loadOnboarding()));
    return StepOutcome.completed();
  }

  private StepOutcome buildAttachments(StepContext context) {
    for (AttachmentTemplate attachment : attachments(context.loadOnboarding())) {
      onboardingService.createAttachment(attachment(attachment, context));
      onboardingService.saveTokenWithAttachment(attachment(attachment, context));
    }
    return StepOutcome.completed();
  }

  private List<AttachmentTemplate> attachments(Onboarding onboarding) {
    ProductResponse product = productService.getValidProduct(onboarding.getProductId());
    return ProductConfigUtils.attachments(
            product,
            OnboardingType.INSTITUTION,
            InstitutionUtils.getCurrentInstitutionType(onboarding))
        .stream()
        .filter(attachment -> attachment.getWorkflowType().contains(onboarding.getWorkflowType()))
        .filter(attachment -> onboarding.getStatus() == attachment.getWorkflowState())
        .toList();
  }

  private static OnboardingAttachment attachment(
      AttachmentTemplate attachment, StepContext context) {
    return OnboardingAttachment.builder()
        .attachment(attachment)
        .onboarding(context.loadOnboarding())
        .build();
  }

  private StepOutcome createAggregatesCsv(StepContext context) {
    try (Response response =
        documentService.uploadAggregatesCsv(
            contractService.requestUploadAggregatesCsv(
                WorkflowObjects.of(context.loadOnboarding())))) {
      if (response.getStatusInfo().getFamily() != Response.Status.Family.SUCCESSFUL) {
        throw new GenericOnboardingException(
            "Aggregates CSV refused with status " + response.getStatus());
      }
    }
    return StepOutcome.completed();
  }
}
