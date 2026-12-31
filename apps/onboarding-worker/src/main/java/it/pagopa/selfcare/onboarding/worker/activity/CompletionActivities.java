package it.pagopa.selfcare.onboarding.worker.activity;

import static it.pagopa.selfcare.workflow.definition.StepCode.ACTIVATE_CONTRACT;
import static it.pagopa.selfcare.workflow.definition.StepCode.CLEAR_CONTRACT_UPDATE_FLAG;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_AGGREGATE_USERS;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_DELEGATION;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_INSTITUTION;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_ONBOARDING;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_TEST_PRODUCT_ONBOARDINGS;
import static it.pagopa.selfcare.workflow.definition.StepCode.CREATE_USERS;
import static it.pagopa.selfcare.workflow.definition.StepCode.OVERRIDE_PENDING_ONBOARDINGS;
import static it.pagopa.selfcare.workflow.definition.StepCode.RESOLVE_AGGREGATOR_INSTITUTION;
import static it.pagopa.selfcare.workflow.definition.StepCode.STORE_ACTIVATED_AT;
import static it.pagopa.selfcare.workflow.definition.StepCode.SYNC_PRODUCT_USERS;
import static it.pagopa.selfcare.workflow.definition.StepCode.UPDATE_EXPIRY;
import static java.util.Map.entry;

import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowValue;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.openapi.quarkus.core_json.model.DelegationResponse;

/** Effects of an activation on institutions, users, delegations and other onboardings. */
@ApplicationScoped
@RequiredArgsConstructor
public class CompletionActivities implements ActivityGroup {

  private final CompletionService completionService;
  private final OnboardingService onboardingService;
  private final OnboardingMapper onboardingMapper;

  @Override
  public Map<StepCode, StepHandler> handlers() {
    return Map.ofEntries(
        entry(CREATE_INSTITUTION, this::createInstitution),
        entry(RESOLVE_AGGREGATOR_INSTITUTION, this::resolveAggregatorInstitution),
        entry(CREATE_ONBOARDING, this::createOnboarding),
        entry(CREATE_DELEGATION, this::createDelegation),
        entry(CREATE_USERS, this::createUsers),
        entry(CREATE_AGGREGATE_USERS, this::createAggregateUsers),
        entry(CREATE_TEST_PRODUCT_ONBOARDINGS, this::createTestProductOnboardings),
        entry(STORE_ACTIVATED_AT, effect(completionService::persistActivatedAt)),
        entry(UPDATE_EXPIRY, effect(onboardingService::updateOnboardingExpiringDate)),
        entry(SYNC_PRODUCT_USERS, effect(completionService::syncProductUsers)),
        entry(ACTIVATE_CONTRACT, effect(completionService::activateContract)),
        entry(CLEAR_CONTRACT_UPDATE_FLAG, effect(completionService::clearContractUpdateRequired)),
        entry(OVERRIDE_PENDING_ONBOARDINGS, effect(completionService::overridePendingOnboardings)));
  }

  private static StepHandler effect(Consumer<Onboarding> activity) {
    return context -> {
      activity.accept(context.loadOnboarding());
      return StepOutcome.completed();
    };
  }

  private StepOutcome createInstitution(StepContext context) {
    return institutionId(
        completionService.createInstitutionAndPersistInstitutionId(context.loadOnboarding()));
  }

  private StepOutcome resolveAggregatorInstitution(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    completionService.resolveAggregatorInstitutionId(onboarding);
    return institutionId(onboarding.getInstitution().getId());
  }

  /** The steps after this one cannot work without it, so a missing ID stops here. */
  private static StepOutcome institutionId(String institutionId) {
    if (StringUtils.isBlank(institutionId)) {
      throw new GenericOnboardingException("Institution not resolved");
    }
    return StepOutcome.completed(WorkflowValue.INSTITUTION_ID, institutionId);
  }

  private StepOutcome createOnboarding(StepContext context) {
    completionService.persistOnboarding(asStarted(context));
    return StepOutcome.completed();
  }

  private StepOutcome createDelegation(StepContext context) {
    String delegationId = completionService.createDelegation(context.loadOnboarding());
    if (StringUtils.isBlank(delegationId)) {
      throw new GenericOnboardingException("Delegation not created");
    }
    return StepOutcome.completed(WorkflowValue.DELEGATION_ID, delegationId);
  }

  private StepOutcome createUsers(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    context
        .execution()
        .output(WorkflowValue.DELEGATION_ID)
        .ifPresent(onboarding::setDelegationId);
    completionService.persistUsers(onboarding);
    return StepOutcome.completed();
  }

  private StepOutcome createAggregateUsers(StepContext context) {
    for (DelegationResponse delegation :
        completionService.retrieveAggregates(context.loadOnboarding())) {
      completionService.persistUsers(
          onboardingMapper.mapToOnboardingFromDelegation(context.loadOnboarding(), delegation));
    }
    return StepOutcome.completed();
  }

  private StepOutcome createTestProductOnboardings(StepContext context) {
    List<String> testProducts = context.loadOnboarding().getTestEnvProductIds();
    if (testProducts != null) {
      for (String testProduct : testProducts) {
        Onboarding onboarding = asStarted(context);
        onboarding.setProductId(testProduct);
        completionService.persistOnboarding(onboarding);
        completionService.persistUsers(onboarding);
      }
    }
    return StepOutcome.completed();
  }

  /**
   * The activation date is sent only when it was there before this execution: the one stored by its
   * own steps must not change the request when a step is repeated.
   */
  private static Onboarding asStarted(StepContext context) {
    Onboarding onboarding = context.loadOnboarding();
    if (!context.execution().activatedAtPresent()) {
      onboarding.setActivatedAt(null);
    }
    return onboarding;
  }
}
