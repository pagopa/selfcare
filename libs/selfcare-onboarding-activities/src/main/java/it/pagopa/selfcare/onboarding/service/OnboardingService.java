package it.pagopa.selfcare.onboarding.service;

import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionSendEmail;
import it.pagopa.selfcare.onboarding.dto.NotificationCountResult;
import it.pagopa.selfcare.onboarding.dto.ResendNotificationsFilters;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingAttachment;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflow;
import it.pagopa.selfcare.onboarding.entity.User;
import java.util.List;
import java.util.Optional;

public interface OnboardingService {

  String USERS_FIELD_LIST = "fiscalCode,familyName,name";
  String USERS_WORKS_FIELD_LIST = "fiscalCode,familyName,name,workContacts";

  Optional<Onboarding> getOnboarding(String onboardingId);

  void createContract(OnboardingWorkflow onboardingWorkflow);

  void createAttachment(OnboardingAttachment onboardingAttachment);

  void saveTokenWithContract(OnboardingWorkflow onboardingWorkflow);

  void saveTokenWithAttachment(OnboardingAttachment onboardingAttachment);

  void sendMailRegistration(Onboarding onboarding);

  /**
   * @return false when user-ms did not accept the email
   */
  boolean sendMailRegistrationForUser(Onboarding onboarding);

  /**
   * @return false when user-ms did not accept the email
   */
  boolean sendMailRegistrationForUserRequester(Onboarding onboarding);

  /**
   * @return false when user-ms did not accept the email
   */
  boolean sendMailManagingInstitution(ManagingInstitutionSendEmail managingInstitutionEmailRequest);

  void sendMailRegistrationForContract(OnboardingWorkflow onboardingWorkflow);

  void sendMailRegistrationForContractAggregator(Onboarding onboarding);

  void sendMailRegistrationForContractWhenApprove(OnboardingWorkflow onboardingWorkflow);

  void sendMailRegistrationApprove(Onboarding onboarding);

  void updateOnboardingExpiringDate(Onboarding onboarding);

  void sendMailOnboardingApprove(Onboarding onboarding);

  String getValidManagerId(List<User> users);

  /**
   * Applies the outcome of a Durable transition only if the onboarding is still in {@code
   * expectedStatus} and owned by the Function.
   */
  void updateOnboardingStatus(
      String onboardingId, OnboardingStatus expectedStatus, OnboardingStatus status);

  /** Records a failed Durable orchestration, unless the onboarding already has a final status. */
  void updateOnboardingStatusAndInstanceId(String onboardingId, OnboardingStatus status, String instanceId);

  List<NotificationCountResult> countNotifications(String productId, String from, String to);

  List<Onboarding> getOnboardingsToResend(ResendNotificationsFilters filters, int page, int pageSize);

  List<String> findByInstitutionAndProduct(String institutionId, String productId);

  /** Ids of the contract updates of the given adhesion that may own a contract to delete (PENDING or COMPLETED). */
  List<String> findContractUpdateIdsWithContract(String referenceOnboardingId);

  void rejectPendingContractUpdates(String referenceOnboardingId);
}
