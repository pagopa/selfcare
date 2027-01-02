package it.pagopa.selfcare.onboarding.worker.activity;

import static it.pagopa.selfcare.workflow.definition.StepCode.NOTIFY_MANAGING_INSTITUTION;
import static it.pagopa.selfcare.workflow.definition.StepCode.NOTIFY_REQUESTER_IF_PRESENT;
import static it.pagopa.selfcare.workflow.definition.StepCode.NOTIFY_USERS;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_APPROVAL_REQUEST;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_APPROVED_REGISTRATION_MAIL;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_COMPLETION_MAIL;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_CONTRACT_MAIL;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_PT_APPROVAL_REQUEST;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_REGISTRATION_RECEIPT;
import static it.pagopa.selfcare.workflow.definition.StepCode.SEND_REJECTION_MAIL;

import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionSendEmail;
import it.pagopa.selfcare.onboarding.dto.UserMail;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.service.UserService;
import it.pagopa.selfcare.onboarding.worker.engine.WorkflowEvents;
import it.pagopa.selfcare.workflow.definition.StepCode;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ManagingInstitution;

/** Emails. Each one is recorded before and after the delivery, recipient by recipient. */
@ApplicationScoped
@RequiredArgsConstructor
public class MailActivities implements ActivityGroup {

  /** Recipient of the emails that are sent once per onboarding, with every address in it. */
  static final String ONBOARDING = "onboarding";

  private static final String REJECTED_BY_USER = "REJECTED_BY_USER";

  private final OnboardingService onboardingService;
  private final CompletionService completionService;
  private final DocumentService documentService;
  private final ProductService productService;
  private final UserService userService;
  private final OnboardingMapper onboardingMapper;
  private final WorkflowEvents events;

  @Override
  public Map<StepCode, StepHandler> handlers() {
    return Map.of(
        SEND_CONTRACT_MAIL,
            single(
                onboarding ->
                    onboardingService.sendMailRegistrationForContract(
                        WorkflowObjects.of(onboarding))),
        SEND_APPROVED_REGISTRATION_MAIL,
            single(
                onboarding ->
                    onboardingService.sendMailRegistrationForContractWhenApprove(
                        WorkflowObjects.of(onboarding))),
        SEND_REGISTRATION_RECEIPT, single(onboardingService::sendMailRegistration),
        SEND_APPROVAL_REQUEST, single(onboardingService::sendMailOnboardingApprove),
        SEND_PT_APPROVAL_REQUEST, single(onboardingService::sendMailRegistrationApprove),
        SEND_COMPLETION_MAIL,
            single(
                onboarding ->
                    completionService.sendCompletedEmail(WorkflowObjects.of(onboarding))),
        SEND_REJECTION_MAIL, this::sendRejectionMail,
        NOTIFY_USERS, this::notifyUsers,
        NOTIFY_REQUESTER_IF_PRESENT, this::notifyRequester,
        NOTIFY_MANAGING_INSTITUTION, this::notifyManagingInstitution);
  }

  private static StepHandler single(Consumer<Onboarding> mail) {
    return context -> {
      Onboarding onboarding = context.loadOnboarding();
      context.deliverOnce(ONBOARDING, () -> mail.accept(onboarding));
      return StepOutcome.completed();
    };
  }

  private StepOutcome sendRejectionMail(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    if (!REJECTED_BY_USER.equals(onboarding.getReasonForReject())) {
      context.deliverOnce(ONBOARDING, () -> completionService.sendMailRejection(onboarding));
    }
    return StepOutcome.completed();
  }

  /** Email sent by user-ms. If it is refused the workflow goes on, with an alert. */
  private void request(StepContext context, String recipient, BooleanSupplier email) {
    if (!context.requestOnce(recipient, email)) {
      events.notificationFailed(context.execution(), context.code().name(), recipient);
    }
  }

  private StepOutcome notifyUsers(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    for (User user : onboarding.getUsers()) {
      request(
          context,
          user.getId() + ":" + user.getRole(),
          () ->
              onboardingService.sendMailRegistrationForUser(
                  onboardingMapper.mapToOnboardingWithSingleUser(onboarding, user)));
    }
    return StepOutcome.completed();
  }

  private StepOutcome notifyRequester(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    if (onboarding.getUserRequester() != null
        && onboarding.getUserRequester().getUserMailUuid() != null) {
      request(
          context,
          ONBOARDING,
          () -> onboardingService.sendMailRegistrationForUserRequester(onboarding));
    }
    return StepOutcome.completed();
  }

  /** The next signer is the managing institution after the one that has just signed. */
  private StepOutcome notifyManagingInstitution(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    DocumentResponse document = documentService.getDocumentByOnboardingId(onboarding.getId());
    int nextStep = Optional.ofNullable(document.getSigningStep()).orElse(1) + 1;
    ManagingInstitution next =
        Optional.ofNullable(
                productService
                    .getValidProduct(onboarding.getProductId())
                    .getManagingInstitutions())
            .orElse(List.of())
            .stream()
            .filter(
                institution ->
                    institution.getSigningStep() != null
                        && institution.getSigningStep() == nextStep)
            .findFirst()
            .orElseThrow(
                () ->
                    new GenericOnboardingException(
                        "No managing institution for signing step " + nextStep));
    List<UserMail> users =
        userService.findEmailByInstitutionAndProducts(
            next.getInstitutionId(), List.of(document.getProductId()));
    for (UserMail user : users) {
      request(
          context,
          user.getUserId(),
          () ->
              onboardingService.sendMailManagingInstitution(
                  ManagingInstitutionSendEmail.builder()
                      .managingInstitutionId(next.getInstitutionId())
                      .productId(document.getProductId())
                      .onboardingInstitutionDescription(
                          onboarding.getInstitution().getDescription())
                      .userMailUuid(user.getUserMailUuid())
                      .userId(user.getUserId())
                      .tenantId(TenantContext.requiredTenant())
                      .build()));
    }
    return StepOutcome.completed();
  }
}
