package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflow;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflowAggregator;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflowInstitution;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflowType;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflowUser;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflowUserEa;

/** Chooses the contract and mail templates of a workflow type. */
final class WorkflowObjects {

  private WorkflowObjects() {}

  static OnboardingWorkflow of(Onboarding onboarding) {
    WorkflowType workflowType = onboarding.getWorkflowType();
    return switch (workflowType) {
      case USERS, USERS_PG ->
          new OnboardingWorkflowUser(onboarding, OnboardingWorkflowType.USER.name());
      case USERS_EA ->
          new OnboardingWorkflowUserEa(onboarding, OnboardingWorkflowType.USER_EA.name());
      case CONTRACT_REGISTRATION_AGGREGATOR,
              INCREMENT_REGISTRATION_AGGREGATOR,
              CONFIRMATION_AGGREGATOR ->
          new OnboardingWorkflowAggregator(onboarding, OnboardingWorkflowType.AGGREGATOR.name());
      case CONFIRMATION_AGGREGATE ->
          new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.AGGREGATOR.name());
      default ->
          new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());
    };
  }
}
