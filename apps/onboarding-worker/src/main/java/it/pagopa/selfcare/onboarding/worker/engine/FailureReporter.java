package it.pagopa.selfcare.onboarding.worker.engine;

import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Optional;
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

  public void report(Execution execution) {
    Optional<Command> command =
        onboardings
            .find(execution.onboardingId())
            .flatMap(OnboardingRecord::command)
            .filter(pending -> execution.commandId().equals(pending.id()));
    if (command.isPresent()) {
      report(execution, command.get());
    } else {
      executions.failureReported(execution.id(), Instant.now());
    }
  }

  /** The write is conditional: a command replaced in the meantime does not fail anything. */
  public void report(Execution execution, Command command) {
    if (!OnboardingRecord.isFinal(command.recordedStatus())) {
      onboardings.fail(execution.onboardingId(), command);
    }
    executions.failureReported(execution.id(), Instant.now());
  }
}
