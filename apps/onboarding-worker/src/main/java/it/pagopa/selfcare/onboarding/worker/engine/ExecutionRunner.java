package it.pagopa.selfcare.onboarding.worker.engine;

import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.service.OnboardingRepositoryService;
import it.pagopa.selfcare.onboarding.worker.activity.ActivityRegistry;
import it.pagopa.selfcare.onboarding.worker.activity.StepContext;
import it.pagopa.selfcare.onboarding.worker.activity.StepHandler;
import it.pagopa.selfcare.onboarding.worker.activity.StepOutcome;
import it.pagopa.selfcare.onboarding.worker.config.Backoff;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.execution.Attempt;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.LeaseLostException;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import it.pagopa.selfcare.onboarding.worker.execution.PlannedStep;
import it.pagopa.selfcare.onboarding.worker.execution.PlannedTransition;
import it.pagopa.selfcare.onboarding.worker.plan.TransitionSelector;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import it.pagopa.selfcare.workflow.execution.StepStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;

/**
 * Brings one claimed execution as far as possible: to its commit, to the next retry or to an
 * incident. It keeps nothing in memory between two calls.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class ExecutionRunner {

  /** Phases recorded in the history like the steps, with the same retry rule. */
  static final String SELECTION = "TRANSITION_SELECTION";

  static final String RUNNER = "RUNNER";
  static final String COMMIT = "COMMIT";

  private final ExecutionStore executions;
  private final OnboardingStore onboardings;
  private final OnboardingRepositoryService onboardingRepository;
  private final TransitionSelector selector;
  private final ActivityRegistry activities;
  private final AttemptExecutor attempts;
  private final FailureReporter failureReporter;
  private final WorkflowEvents events;
  private final WorkerConfig config;

  /**
   * @param stopping true when the worker is shutting down: the work is given back before the next
   *     step
   */
  public void run(Execution claimed, BooleanSupplier stopping) {
    try (TenantContext.Scope ignored = TenantContext.open(claimed.tenantId())) {
      events.claimed(claimed);
      new Run(claimed, stopping).execute();
    } catch (LeaseLostException exception) {
      events.leaseLost(claimed);
    }
  }

  private final class Run {

    private final BooleanSupplier stopping;
    private Execution execution;
    private OnboardingRecord onboarding;
    private Command command;

    private Run(Execution execution, BooleanSupplier stopping) {
      this.execution = execution;
      this.stopping = stopping;
    }

    private void execute() {
      Instant startedAt = Instant.now();
      try {
        advance();
      } catch (LeaseLostException exception) {
        throw exception;
      } catch (RuntimeException exception) {
        // The steps handle their own failures: here only the database can be the cause. If this
        // write fails as well, the lease expires and another worker takes over.
        handleFailure(RUNNER, false, exception, startedAt);
      }
    }

    private void advance() {
      if (Stream.of(CommandEvent.values()).noneMatch(e -> e.name().equals(execution.event()))) {
        openIncident(IncidentCause.UNEXPECTED_ERROR, null, 0, "Unknown event", null);
        return;
      }
      if (!isRelevant()) {
        return;
      }
      Optional<StepCode> uncertain = execution.uncertainStep();
      if (uncertain.isPresent()) {
        openIncident(
            IncidentCause.UNCERTAIN_EFFECT,
            uncertain.get().name(),
            execution.attempts(),
            "Interrupted delivery",
            null);
        return;
      }
      if (execution.leaseExpiries() >= config.maxLeaseExpiries()) {
        openIncident(
            IncidentCause.REPEATED_CRASH,
            currentPhase(),
            execution.leaseExpiries(),
            "Worker stopped during the step",
            null);
        return;
      }
      execution = executions.start(execution, onboarding.isActivated(), Instant.now());
      if (execution.transition().isEmpty() && !selectTransition()) {
        return;
      }
      PlannedTransition transition = execution.transition().orElseThrow();
      for (PlannedStep step : transition.steps()) {
        if (execution.stepStatus(step.code()) == StepStatus.PENDING && !process(step)) {
          return;
        }
      }
      commit(transition);
    }

    /** Returns false when the run ends here. */
    private boolean process(PlannedStep step) {
      if (!step.applies()) {
        execution = executions.skipStep(execution, step.code(), Instant.now());
        return true;
      }
      if (stopping.getAsBoolean()) {
        executions.release(execution, Instant.now());
        return false;
      }
      if (isTooLate(step.code().name())) {
        return false;
      }
      // A rejection or a deletion accepted in the meantime stops the remaining effects.
      return isRelevant() && runStep(step);
    }

    private boolean runStep(PlannedStep step) {
      StepCode code = step.code();
      StepHandler handler = activities.handler(code);
      StepContext context = new StepContext(executions, onboardingRepository, execution, code);
      Instant startedAt = Instant.now();
      StepOutcome outcome;
      try {
        outcome = attempts.run(execution, activities.timeout(code), () -> handler.run(context));
      } catch (LeaseLostException exception) {
        context.cancel();
        throw exception;
      } catch (RuntimeException exception) {
        if (context.cancel()) {
          Attempt attempt = failed(code.name(), startedAt, FailureKind.describe(exception));
          openIncident(
              IncidentCause.UNCERTAIN_EFFECT,
              code.name(),
              attempt.number(),
              attempt.error(),
              attempt);
          return false;
        }
        return handleFailure(code.name(), step.optional(), exception, startedAt);
      }
      Instant now = Instant.now();
      if (outcome instanceof StepOutcome.Waiting waiting) {
        executions.waitForChildren(execution, waiting.until(), now);
        return false;
      }
      execution =
          executions.completeStep(
              execution,
              code,
              ((StepOutcome.Completed) outcome).outputs(),
              new Attempt(
                  code.name(),
                  execution.attempts() + 1,
                  startedAt,
                  now,
                  Attempt.Outcome.SUCCEEDED,
                  null,
                  config.revision()),
              now);
      events.stepCompleted(execution, code.name(), Duration.between(startedAt, now).toMillis());
      return true;
    }

    private boolean selectTransition() {
      if (isTooLate(SELECTION)) {
        return false;
      }
      Instant startedAt = Instant.now();
      try {
        TransitionSelector.Choice choice =
            attempts.run(
                execution,
                config.timeouts().step(),
                () -> selector.select(execution, onboarding));
        if (choice.plan() == null) {
          executions.closeReviews(
              execution.onboardingId(), "ONBOARDING_REJECTED", Instant.now());
        }
        execution =
            executions.begin(execution, choice.plan(), choice.transition(), Instant.now());
        return true;
      } catch (LeaseLostException exception) {
        throw exception;
      } catch (RuntimeException exception) {
        return handleFailure(SELECTION, false, exception, startedAt);
      }
    }

    private void commit(PlannedTransition transition) {
      if (transition.to() == null) {
        close(ExecutionStatus.SUCCEEDED, null);
        return;
      }
      execution = executions.committing(execution, Instant.now());
      if (onboardings.commit(execution.onboardingId(), command, transition.to().name())) {
        close(ExecutionStatus.SUCCEEDED, null);
      } else {
        explainRefusedCommit();
      }
    }

    /** Either applied by a run that stopped right after, or replaced: the marker tells which. */
    private void explainRefusedCommit() {
      if (isRelevant()) {
        // The read is older than what refused the write: it counts as a failed attempt.
        throw new IllegalStateException("The commit was refused");
      }
    }

    /**
     * Reads the onboarding again and compares it with the command. When they do not match, this
     * also decides what to do with the execution.
     */
    private boolean isRelevant() {
      Optional<OnboardingRecord> found = onboardings.find(execution.onboardingId());
      String mismatch = found.isEmpty() ? "ONBOARDING_NOT_FOUND" : mismatch(found.get());
      if (mismatch == null) {
        onboarding = found.get();
        command = onboarding.command().orElseThrow();
        return true;
      }
      if (found.isPresent()
          && execution.commandId().equals(found.get().lastAppliedCommandId())) {
        close(ExecutionStatus.SUCCEEDED, null);
      } else if (found.isPresent() && isUnknownEngine(found.get().engine())) {
        openIncident(
            IncidentCause.UNEXPECTED_ERROR, null, execution.attempts(), "Unknown engine", null);
      } else {
        supersede(mismatch);
      }
      return false;
    }

    /** Believed only if it lasts: the read can be older than the command. */
    private void supersede(String mismatch) {
      Instant now = Instant.now();
      Duration confirmation = config.mismatchConfirmation();
      boolean confirmed =
          execution
              .mismatchSince()
              .map(since -> !since.plus(confirmation).isAfter(now))
              .orElse(false);
      if (confirmed) {
        close(ExecutionStatus.SUPERSEDED, mismatch);
      } else {
        executions.confirmMismatchLater(execution, now.plus(confirmation), now);
      }
    }

    private String mismatch(OnboardingRecord current) {
      Command pending = current.command().orElse(null);
      if (!WorkflowEngine.WORKER.name().equals(current.engine())) {
        return "NOT_ASSIGNED_TO_WORKER";
      }
      if (pending == null || !execution.commandId().equals(pending.id())) {
        return "COMMAND_REPLACED";
      }
      if (!pending.isReady()) {
        return "COMMAND_NOT_READY";
      }
      if (!execution.event().equals(pending.event())) {
        return "EVENT_CHANGED";
      }
      if (pending.expectedRevision() != current.revision()) {
        return "REVISION_CHANGED";
      }
      if (!current.status().equals(pending.recordedStatus())) {
        return "STATUS_CHANGED";
      }
      return null;
    }

    private boolean isUnknownEngine(String marker) {
      return marker != null
          && Stream.of(WorkflowEngine.values()).noneMatch(engine -> engine.name().equals(marker));
    }

    private boolean isTooLate(String step) {
      Instant deadline =
          execution.startedAt().orElseGet(Instant::now).plus(config.maxTransitionDuration());
      if (Instant.now().isBefore(deadline)) {
        return false;
      }
      openIncident(
          IncidentCause.DEADLINE_EXCEEDED,
          step,
          execution.attempts(),
          "Transition not completed in time",
          null);
      return true;
    }

    /** Returns true only when an optional step has given up and the next one can run. */
    private boolean handleFailure(
        String step, boolean optional, RuntimeException exception, Instant startedAt) {
      FailureKind kind = FailureKind.of(exception);
      Attempt attempt = failed(step, startedAt, FailureKind.describe(exception));
      Instant now = Instant.now();
      if (kind.retryable() && attempt.number() < config.retry().maxAttempts()) {
        Instant nextAttemptAt = now.plus(Backoff.after(attempt.number(), config.retry()));
        executions.retryLater(execution, attempt, nextAttemptAt, now);
        events.attemptFailed(execution, step, attempt.number(), attempt.error(), nextAttemptAt);
        return false;
      }
      if (optional) {
        execution =
            executions.failOptionalStep(execution, StepCode.valueOf(step), attempt, now);
        events.optionalStepFailed(execution, step, attempt.error());
        return true;
      }
      openIncident(kind.cause(), step, attempt.number(), attempt.error(), attempt);
      return false;
    }

    private void openIncident(
        IncidentCause cause, String step, int attemptCount, String error, Attempt attempt) {
      Command failed = command == null ? readCommand() : command;
      Execution stopped =
          executions.openIncident(
              execution, failed, cause, step, attemptCount, error, attempt, Instant.now());
      events.incidentOpened(execution, cause, step, error);
      if (failed == null || !cause.failsOnboarding()) {
        return;
      }
      try {
        failureReporter.report(stopped, failed);
      } catch (RuntimeException exception) {
        // The incident is saved: the recovery scan completes the write.
        events.passFailed("failure_report", execution.tenantId(), exception);
      }
    }

    /** For an incident opened before the onboarding was checked. */
    private Command readCommand() {
      return onboardings
          .find(execution.onboardingId())
          .flatMap(OnboardingRecord::command)
          .filter(pending -> execution.commandId().equals(pending.id()))
          .orElse(null);
    }

    private void close(ExecutionStatus status, String reason) {
      executions.close(execution, status, reason, Instant.now());
      events.closed(execution, status, reason);
    }

    private Attempt failed(String step, Instant startedAt, String error) {
      return new Attempt(
          step,
          execution.attempts() + 1,
          startedAt,
          Instant.now(),
          Attempt.Outcome.FAILED,
          error,
          config.revision());
    }

    private String currentPhase() {
      if (execution.transition().isEmpty()) {
        return SELECTION;
      }
      return execution.transition().get().steps().stream()
          .map(PlannedStep::code)
          .filter(code -> execution.stepStatus(code) == StepStatus.PENDING)
          .findFirst()
          .map(Enum::name)
          .orElse(COMMIT);
    }
  }
}
