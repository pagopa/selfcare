package it.pagopa.selfcare.onboarding.worker.engine;

import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import lombok.RequiredArgsConstructor;

/**
 * Shows an incident on the onboarding as {@code FAILED}. The incident is always saved first: if the
 * worker stops in between, the recovery scan calls this again.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class FailureReporter {

  private final ExecutionStore executions;
  private final OnboardingStore onboardings;

  public void report(Execution stopped) {
    onboardings
        .find(stopped.onboardingId())
        .flatMap(OnboardingRecord::command)
        .filter(stopped::isStoppedOn)
        .ifPresentOrElse(
            command -> report(stopped, command),
            () -> executions.failureReported(stopped, Instant.now()));
  }

  /** The write is conditional: a command replaced or resumed in the meantime does not fail. */
  public void report(Execution stopped, Command command) {
    if (!OnboardingRecord.isFinal(command.recordedStatus())) {
      onboardings.fail(stopped.onboardingId(), command);
    }
    executions.failureReported(stopped, Instant.now());
  }
}
