package it.pagopa.selfcare.onboarding.service.helper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.repository.WorkflowExecutionRepository;
import it.pagopa.selfcare.onboarding.service.OrchestrationService;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowCommandHelperTest {

  private static final String ID = "onboarding-id";

  private final WorkflowExecutionRepository executions = mock(WorkflowExecutionRepository.class);
  private final OrchestrationService orchestrationService = mock(OrchestrationService.class);
  private final WorkflowCommandHelper helper =
      new WorkflowCommandHelper(
          mock(OnboardingRepository.class),
          executions,
          orchestrationService,
          Duration.ofMinutes(2),
          Duration.ofMillis(10),
          Duration.ofMillis(200));

  @BeforeEach
  void setUp() {
    when(executions.enqueue(any(), any())).thenReturn(Uni.createFrom().voidItem());
  }

  @Test
  void waitEndsWhenTheExecutionCloses() {
    when(executions.findStatus(any(), any()))
        .thenReturn(
            Uni.createFrom().nullItem(),
            Uni.createFrom().item(ExecutionStatus.RUNNING),
            Uni.createFrom().item(ExecutionStatus.SUCCEEDED));

    helper.start(onboarding(CommandState.READY), "60").await().indefinitely();

    verify(executions, times(3)).findStatus(any(), any());
    verifyNoInteractions(orchestrationService);
  }

  @Test
  void waitFailsWhenTheExecutionStopsWithAnIncident() {
    when(executions.findStatus(any(), any()))
        .thenReturn(Uni.createFrom().item(ExecutionStatus.NEEDS_REVIEW));
    var outcome = helper.start(onboarding(CommandState.READY), "60").await();

    assertThrows(IllegalStateException.class, outcome::indefinitely);
  }

  @Test
  void waitIsLimitedAndTheAcceptedWorkContinues() {
    when(executions.findStatus(any(), any()))
        .thenReturn(Uni.createFrom().item(ExecutionStatus.RUNNING));
    var outcome = helper.start(onboarding(CommandState.READY), "60").await();

    assertDoesNotThrow(() -> outcome.atMost(Duration.ofSeconds(5)));
  }

  @Test
  void withoutATimeoutTheOutcomeIsNotRead() {
    helper.start(onboarding(CommandState.READY), null).await().indefinitely();

    verify(executions).enqueue(any(), any());
    verify(executions, never()).findStatus(any(), any());
  }

  @Test
  void commandStillInPreparationIsNotStarted() {
    helper.start(onboarding(CommandState.PREPARING), "60").await().indefinitely();

    verifyNoInteractions(executions, orchestrationService);
  }

  private Onboarding onboarding(CommandState state) {
    Onboarding onboarding = new Onboarding();
    onboarding.setId(ID);
    onboarding.setEngine("WORKER");
    onboarding.setRevision(0L);
    onboarding.setStatus(OnboardingStatus.PENDING);
    helper.recordFirstCommand(onboarding, state);
    return onboarding;
  }
}
