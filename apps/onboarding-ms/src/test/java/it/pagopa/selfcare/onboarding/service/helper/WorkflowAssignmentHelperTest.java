package it.pagopa.selfcare.onboarding.service.helper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.repository.WorkflowExecutionRepository;
import it.pagopa.selfcare.onboarding.service.OrchestrationService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.TransitionResolver;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openapi.quarkus.product_json.model.WorkflowBindingResponse;

class WorkflowAssignmentHelperTest {

  private static final String PRODUCT = "prod-pn-pg";

  private final TenantContext tenantContext = mock(TenantContext.class);
  private final ProductService productService = mock(ProductService.class);

  @BeforeEach
  void setUp() {
    when(tenantContext.requiredTenantId()).thenReturn("PNPG");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "PNPG:prod-pn-pg:USERS_PG",
        "*:*:*",
        "pnpg:*:USERS_PG",
        "AR:*:*, PNPG:prod-pn-pg:*",
      })
  void matchingAssignmentGivesTheOnboardingToTheWorker(String assignments) {
    when(productService.getWorkflowBinding(PRODUCT, "USERS_PG"))
        .thenReturn(Uni.createFrom().nullItem());
    Onboarding onboarding = onboarding(WorkflowType.USERS_PG, OnboardingStatus.PENDING);

    helper(true, true, assignments).assign(onboarding).await().indefinitely();

    assertEquals("WORKER", onboarding.getEngine());
    assertEquals(0L, onboarding.getRevision());
    assertEquals("JAVA", onboarding.getPlanSource());
    assertEquals("users-pg", onboarding.getDefinitionId());
    assertEquals(JavaWorkflowPlans.VERSION, onboarding.getDefinitionVersion());
    assertEquals("PROCESSING_REQUESTED", onboarding.getPendingCommand().getEvent());
    assertEquals("READY", onboarding.getPendingCommand().getState());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "true  | true  | AR:*:*",
        "true  | true  | PNPG:prod-pn:*",
        "true  | true  | PNPG:*:USERS",
        "true  | true  | ''",
        "true  | false | *:*:*",
        "false | true  | *:*:*",
      })
  void anyOtherOnboardingStaysOnDurable(
      boolean orchestrationEnabled, boolean workerEnabled, String assignments) {
    Onboarding onboarding = onboarding(WorkflowType.USERS_PG, OnboardingStatus.PENDING);

    helper(orchestrationEnabled, workerEnabled, assignments)
        .assign(onboarding)
        .await()
        .indefinitely();

    assertNotAssigned(onboarding);
    verifyNoInteractions(productService);
  }

  @Test
  void workflowTypeWithoutAWorkflowIsNeverAssigned() {
    Onboarding onboarding = onboarding(WorkflowType.USERS_IMPORT, OnboardingStatus.PENDING);

    helper(true, true, "*:*:*").assign(onboarding).await().indefinitely();

    assertNotAssigned(onboarding);
  }

  @Test
  void bindingPinsTheDeclarativeVersion() {
    WorkflowBindingResponse binding =
        new WorkflowBindingResponse().definitionId("for-approve-custom").definitionVersion(3);
    Onboarding onboarding = onboarding(WorkflowType.FOR_APPROVE, OnboardingStatus.REQUEST);

    helper(true, true, "*:*:*")
        .assign(onboarding, binding, CommandState.READY)
        .await()
        .indefinitely();

    assertEquals("DECLARATIVE", onboarding.getPlanSource());
    assertEquals("for-approve-custom", onboarding.getDefinitionId());
    assertEquals(3, onboarding.getDefinitionVersion());
    assertEquals("REQUEST_SUBMITTED", onboarding.getPendingCommand().getEvent());
  }

  @Test
  void onboardingWaitingForItsDocumentsIsAssignedWithoutACommand() {
    Onboarding onboarding =
        onboarding(WorkflowType.CONTRACT_REGISTRATION, OnboardingStatus.REQUESTING);

    helper(true, true, "*:*:*").assign(onboarding, null, CommandState.READY).await().indefinitely();

    assertEquals("WORKER", onboarding.getEngine());
    assertNull(onboarding.getPendingCommand());
  }

  @ParameterizedTest
  @ValueSource(strings = {"PNPG", "PNPG:prod-pn-pg", "PNPG::USERS_PG", "PNPG:*:UNKNOWN", "a:b:c:d"})
  void wrongAssignmentStopsTheStartup(String assignment) {
    assertThrows(IllegalArgumentException.class, () -> helper(true, true, assignment));
  }

  /** Statuses used by onboarding-ms when it creates each type of onboarding. */
  @ParameterizedTest
  @CsvSource({
    "CONTRACT_REGISTRATION, REQUEST",
    "CONTRACT_REGISTRATION_AGGREGATOR, REQUEST",
    "FOR_APPROVE, REQUEST",
    "FOR_APPROVE_PT, REQUEST",
    "FOR_APPROVE_GPU, REQUEST",
    "CONTRACT_WITH_COUNTERSIGNATURE, REQUEST",
    "CONFIRMATION, REQUEST",
    "CONFIRMATION, PENDING",
    "CONFIRMATION_AGGREGATOR, REQUEST",
    "INCREMENT_REGISTRATION_AGGREGATOR, PENDING",
    "IMPORT, PENDING",
    "IMPORT_AGGREGATION, PENDING",
    "USERS, REQUEST",
    "USERS_EA, REQUEST",
    "USERS_PG, PENDING",
    "CONTRACT_UPDATE, REQUEST",
  })
  void firstCommandHasATransitionInTheDefaultPlan(WorkflowType type, OnboardingStatus status) {
    Onboarding onboarding = onboarding(type, status);

    helper(true, true, "*:*:*").assign(onboarding, null, CommandState.READY).await().indefinitely();

    WorkflowEvent event = WorkflowEvent.valueOf(onboarding.getPendingCommand().getEvent());
    assertDoesNotThrow(
        () ->
            TransitionResolver.resolve(
                JavaWorkflowPlans.plan("AR", WorkflowFamily.valueOf(type.name())),
                WorkflowStatus.valueOf(status.name()),
                event,
                () -> SigningOutcome.ALL_SIGNATURES_COLLECTED));
  }

  private static void assertNotAssigned(Onboarding onboarding) {
    assertNull(onboarding.getEngine());
    assertNull(onboarding.getRevision());
    assertNull(onboarding.getDefinitionId());
    assertNull(onboarding.getPendingCommand());
  }

  private WorkflowAssignmentHelper helper(
      boolean orchestrationEnabled, boolean workerEnabled, String assignments) {
    WorkflowCommandHelper commandHelper =
        new WorkflowCommandHelper(
            mock(OnboardingRepository.class),
            mock(WorkflowExecutionRepository.class),
            mock(OrchestrationService.class),
            Duration.ofMinutes(2),
            Duration.ofSeconds(1),
            Duration.ofSeconds(50));
    return new WorkflowAssignmentHelper(
        orchestrationEnabled,
        workerEnabled,
        Optional.of(List.of(assignments.split(","))),
        tenantContext,
        productService,
        commandHelper);
  }

  private static Onboarding onboarding(WorkflowType type, OnboardingStatus status) {
    Onboarding onboarding = new Onboarding();
    onboarding.setId(UUID.randomUUID().toString());
    onboarding.setProductId(PRODUCT);
    onboarding.setWorkflowType(type);
    onboarding.setStatus(status);
    return onboarding;
  }
}
