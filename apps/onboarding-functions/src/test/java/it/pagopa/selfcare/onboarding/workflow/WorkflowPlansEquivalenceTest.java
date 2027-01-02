package it.pagopa.selfcare.onboarding.workflow;

import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.azure.functions.ExecutionContext;
import com.microsoft.durabletask.Task;
import com.microsoft.durabletask.TaskOrchestrationContext;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.dto.UserMail;
import it.pagopa.selfcare.onboarding.entity.AggregateInstitution;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.entity.UserRequester;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.functions.OnboardingFunctions;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.TelemetryService;
import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.StepCondition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.definition.WorkflowTransition;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.NoMatchingTransitionException;
import it.pagopa.selfcare.workflow.plan.TransitionResolver;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.openapi.quarkus.core_json.model.DelegationResponse;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ManagingInstitution;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

/**
 * The plans of onboarding-worker call the same activities as the orchestrator of this Function, in
 * the same order and with the same next status. To be removed together with the orchestrator.
 */
@QuarkusTest
class WorkflowPlansEquivalenceTest {

  private static final int REQUIRED_SIGNATURES = 3;
  private static final int MANAGING_INSTITUTIONS = 1;

  /** They only read what a decision needs. The worker reads the same data without a step. */
  private static final Set<String> READS =
      Set.of(
          GET_ONBOARDING_ACTIVITY,
          GET_LATEST_DOCUMENT_ACTIVITY,
          GET_SIGNING_CONFIGURATION_ACTIVITY,
          GET_MANAGING_INSTITUTION_ACTIVITY,
          GET_USER_EMAIL_UUID_ACTIVITY);

  @Inject OnboardingFunctions function;
  @Inject ObjectMapper objectMapper;
  @InjectMock OnboardingService onboardingService;
  @InjectMock TelemetryService telemetryService;

  /**
   * @param next null when the status does not change
   */
  private record Run(List<String> activities, String next, boolean failed) {}

  static Stream<Arguments> everyCase() {
    return Stream.of(WorkflowFamily.values())
        .flatMap(
            family ->
                Stream.of(WorkflowStatus.values())
                    .filter(status -> status != WorkflowStatus.COMPLETED)
                    .flatMap(
                        status ->
                            signingSteps(family)
                                .boxed()
                                .flatMap(
                                    signingStep ->
                                        Stream.of(true, false)
                                            .map(
                                                complete ->
                                                    Arguments.of(
                                                        family,
                                                        status,
                                                        signingStep,
                                                        complete)))));
  }

  private static IntStream signingSteps(WorkflowFamily family) {
    return family.requiresSigningDecision()
        ? IntStream.rangeClosed(1, REQUIRED_SIGNATURES)
        : IntStream.of(1);
  }

  @ParameterizedTest(name = "{0} in {1}, signing step {2}, complete data {3}")
  @MethodSource("everyCase")
  void plansCallTheActivitiesOfTheOrchestrator(
      WorkflowFamily family, WorkflowStatus status, int signingStep, boolean complete)
      throws JsonProcessingException {
    WorkflowDefinition plan = JavaWorkflowPlans.plan("AR", family);
    Set<WorkflowEvent> events =
        plan.transitions().stream()
            .filter(transition -> transition.from() == status)
            .map(WorkflowTransition::on)
            .collect(Collectors.toSet());

    Run today = runOrchestrator(onboarding(family, status, complete), signingStep);

    if (family == WorkflowFamily.INCREMENT_REGISTRATION_AGGREGATOR
        && status == WorkflowStatus.REQUEST) {
      // Known difference: this branch never advances and onboarding-ms never uses it.
      assertEquals(new Run(List.of(BUILD_CONTRACT_ACTIVITY_NAME), null, false), today);
      assertEquals(Set.of(), events);
    } else if (events.isEmpty()) {
      assertEquals(new Run(List.of(), null, false), today);
    }
    for (WorkflowEvent event : events) {
      assertEquals(
          today, runPlan(plan, event, onboarding(family, status, complete), signingStep));
    }
  }

  private Run runOrchestrator(Onboarding onboarding, int signingStep)
      throws JsonProcessingException {
    List<String> activities = new ArrayList<>();
    TaskOrchestrationContext context = mock(TaskOrchestrationContext.class);
    when(context.getInput(String.class))
        .thenReturn("{\"onboardingId\":\"onboardingId\",\"tenantId\":\"AR\"}");
    when(context.callActivity(anyString(), any(), any(), any()))
        .thenAnswer(
            invocation -> {
              String activity = invocation.getArgument(0);
              if (!READS.contains(activity)) {
                activities.add(activity);
              }
              return completed(
                  result(activity, invocation.getArgument(1), onboarding, signingStep));
            });
    when(context.callSubOrchestrator(anyString(), any(), any()))
        .thenAnswer(
            invocation -> {
              activities.add(invocation.getArgument(0));
              return completed(null);
            });
    when(context.allOf(anyList())).thenAnswer(invocation -> completed(null));
    ExecutionContext functionContext = mock(ExecutionContext.class);
    when(functionContext.getLogger()).thenReturn(Logger.getGlobal());

    try {
      function.onboardingsOrchestrator(context, functionContext);
    } catch (GenericOnboardingException exception) {
      return new Run(activities, null, true);
    }
    ArgumentCaptor<OnboardingStatus> next = ArgumentCaptor.forClass(OnboardingStatus.class);
    verify(onboardingService, Mockito.atMostOnce())
        .updateOnboardingStatus(any(), any(), next.capture());
    return new Run(
        activities, next.getAllValues().isEmpty() ? null : next.getValue().name(), false);
  }

  private Object result(
      String activity, Object input, Onboarding onboarding, int signingStep)
      throws JsonProcessingException {
    return switch (activity) {
      case GET_ONBOARDING_ACTIVITY -> objectMapper.writeValueAsString(onboarding);
      case RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY -> input;
      case RETRIEVE_AGGREGATES_ACTIVITY ->
          objectMapper.writeValueAsString(
              List.of(new DelegationResponse(), new DelegationResponse()));
      case GET_LATEST_DOCUMENT_ACTIVITY -> {
        DocumentResponse document = new DocumentResponse();
        document.setProductId(onboarding.getProductId());
        document.setSigningStep(signingStep);
        yield objectMapper.writeValueAsString(document);
      }
      case GET_SIGNING_CONFIGURATION_ACTIVITY -> {
        SigningConfiguration signing = new SigningConfiguration();
        signing.setRequiredSignatures(REQUIRED_SIGNATURES);
        yield signing;
      }
      case GET_MANAGING_INSTITUTION_ACTIVITY -> {
        ManagingInstitution managingInstitution = new ManagingInstitution();
        managingInstitution.setSigningStep(REQUIRED_SIGNATURES);
        yield new ManagingInstitution[] {managingInstitution};
      }
      case GET_USER_EMAIL_UUID_ACTIVITY ->
          objectMapper.writeValueAsString(
              List.of(new UserMail("user-1", "mail-1"), new UserMail("user-2", "mail-2")));
      default -> "id";
    };
  }

  @SuppressWarnings("unchecked")
  private static Task<Object> completed(Object result) {
    Task<Object> task = mock(Task.class);
    when(task.await()).thenReturn(result);
    return task;
  }

  private static Run runPlan(
      WorkflowDefinition plan, WorkflowEvent event, Onboarding onboarding, int signingStep) {
    WorkflowTransition transition;
    try {
      transition =
          TransitionResolver.resolve(
                  plan,
                  WorkflowStatus.valueOf(onboarding.getStatus().name()),
                  event,
                  () ->
                      SigningOutcome.decide(
                          signingStep, REQUIRED_SIGNATURES, MANAGING_INSTITUTIONS))
              .transition();
    } catch (NoMatchingTransitionException exception) {
      return new Run(List.of(), null, true);
    }
    List<String> activities =
        transition.steps().stream()
            .filter(step -> step.when() == null || applies(step.when(), onboarding))
            .flatMap(step -> activities(step.step(), onboarding))
            .toList();
    return new Run(
        activities,
        transition.to() == transition.from() ? null : transition.to().name(),
        false);
  }

  private static boolean applies(StepCondition condition, Onboarding onboarding) {
    return switch (condition) {
      case INSTITUTION_IS_NOT_PG ->
          onboarding.getInstitution().getInstitutionType() != InstitutionType.PG;
      case IMPORT_MAIL_REQUESTED -> onboarding.getSendMailForImport();
    };
  }

  private static Stream<String> activities(StepCode step, Onboarding onboarding) {
    return switch (step) {
      case CREATE_AGGREGATES_CSV -> Stream.of(CREATE_AGGREGATES_CSV_ACTIVITY);
      case BUILD_ATTACHMENTS -> Stream.of(BUILD_ATTACHMENTS_SAVE_TOKENS_ACTIVITY);
      case BUILD_CONTRACT -> Stream.of(BUILD_CONTRACT_ACTIVITY_NAME);
      case SAVE_TOKEN_WITH_CONTRACT -> Stream.of(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME);
      case SEND_CONTRACT_MAIL -> Stream.of(SEND_MAIL_REGISTRATION_FOR_CONTRACT);
      case SEND_APPROVED_REGISTRATION_MAIL ->
          Stream.of(SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY);
      case SEND_REGISTRATION_RECEIPT -> Stream.of(SEND_MAIL_REGISTRATION_REQUEST_ACTIVITY);
      case SEND_APPROVAL_REQUEST -> Stream.of(SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY);
      case SEND_PT_APPROVAL_REQUEST -> Stream.of(SEND_MAIL_REGISTRATION_APPROVE_ACTIVITY);
      case NOTIFY_USERS ->
          Collections.nCopies(onboarding.getUsers().size(), SEND_MAIL_REGISTRATION_FOR_USER)
              .stream();
      case NOTIFY_REQUESTER_IF_PRESENT ->
          Stream.of(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER)
              .filter(mail -> onboarding.getUserRequester().getUserMailUuid() != null);
      case NOTIFY_MANAGING_INSTITUTION ->
          Collections.nCopies(2, SEND_MAIL_NOTIFICATION_MANAGING_INSTITUTION).stream();
      case SEND_COMPLETION_MAIL -> Stream.of(SEND_MAIL_COMPLETION_ACTIVITY);
      case CREATE_INSTITUTION -> Stream.of(CREATE_INSTITUTION_ACTIVITY);
      case RESOLVE_AGGREGATOR_INSTITUTION ->
          Stream.of(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY);
      case CREATE_ONBOARDING -> Stream.of(CREATE_ONBOARDING_ACTIVITY);
      case CREATE_DELEGATION -> Stream.of(CREATE_DELEGATION_ACTIVITY);
      case CREATE_USERS -> Stream.of(CREATE_USERS_ACTIVITY);
      case CREATE_AGGREGATE_USERS ->
          Stream.of(RETRIEVE_AGGREGATES_ACTIVITY, CREATE_USERS_ACTIVITY, CREATE_USERS_ACTIVITY);
      case SYNC_PRODUCT_USERS -> Stream.of(SYNC_PRODUCT_USERS_ACTIVITY);
      case PROCESS_AGGREGATES -> Stream.of(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR);
      case CREATE_TEST_PRODUCT_ONBOARDINGS ->
          onboarding.getTestEnvProductIds().stream()
              .flatMap(product -> Stream.of(CREATE_ONBOARDING_ACTIVITY, CREATE_USERS_ACTIVITY));
      case STORE_ACTIVATED_AT -> Stream.of(STORE_ONBOARDING_ACTIVATEDAT);
      case UPDATE_EXPIRY -> Stream.of(UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY);
      case ACTIVATE_CONTRACT -> Stream.of(ACTIVATE_CONTRACT_ACTIVITY);
      case CLEAR_CONTRACT_UPDATE_FLAG -> Stream.of(CLEAR_CONTRACT_UPDATE_REQUIRED_ACTIVITY);
      case OVERRIDE_PENDING_ONBOARDINGS -> Stream.of(OVERRIDE_PENDING_ONBOARDINGS);
      case SEND_REJECTION_MAIL -> throw new IllegalArgumentException("Not allowed in a plan");
    };
  }

  /**
   * @param complete false to leave out what makes some activities unnecessary
   */
  private static Onboarding onboarding(
      WorkflowFamily family, WorkflowStatus status, boolean complete) {
    Institution institution = new Institution();
    institution.setInstitutionType(complete ? InstitutionType.PA : InstitutionType.PG);
    UserRequester requester = new UserRequester();
    requester.setUserMailUuid(complete ? "mail" : null);
    AggregateInstitution aggregate = new AggregateInstitution();
    aggregate.setTaxCode("taxCode");
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setTenantId("AR");
    onboarding.setProductId("prod-test");
    onboarding.setWorkflowType(WorkflowType.valueOf(family.name()));
    onboarding.setStatus(OnboardingStatus.valueOf(status.name()));
    onboarding.setProcessedByUserUid("operator");
    onboarding.setInstitution(institution);
    onboarding.setUsers(List.of(user(), user()));
    onboarding.setUserRequester(requester);
    onboarding.setAggregates(List.of(aggregate));
    onboarding.setTestEnvProductIds(complete ? List.of("prod-coll", "prod-atst") : List.of());
    onboarding.setSendMailForImport(complete);
    return onboarding;
  }

  private static User user() {
    User user = new User();
    user.setRole(PartyRole.MANAGER);
    return user;
  }
}
