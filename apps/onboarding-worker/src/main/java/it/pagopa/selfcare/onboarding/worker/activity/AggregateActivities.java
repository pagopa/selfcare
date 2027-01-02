package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.dto.OnboardingAggregateOrchestratorInput;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.worker.activity.AggregateProgress.Entry;
import it.pagopa.selfcare.onboarding.worker.activity.AggregateProgress.State;
import it.pagopa.selfcare.onboarding.worker.config.Backoff;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.engine.FailureKind;
import it.pagopa.selfcare.onboarding.worker.engine.WorkflowEvents;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import it.pagopa.selfcare.onboarding.worker.plan.PlanProvider;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;

/**
 * Starts one onboarding for each aggregate, a batch at a time, and waits for them. As before, the
 * aggregator completes even when some of its aggregates do not.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class AggregateActivities implements ActivityGroup {

  private final ExecutionStore executions;
  private final OnboardingStore onboardings;
  private final PlanProvider plans;
  private final CompletionService completionService;
  private final OnboardingMapper onboardingMapper;
  private final WorkflowEvents events;
  private final WorkerConfig config;

  @Override
  public Map<StepCode, StepHandler> handlers() {
    return Map.of(StepCode.PROCESS_AGGREGATES, this::processAggregates);
  }

  private StepOutcome processAggregates(StepContext context) {
    AggregateProgress progress = new AggregateProgress(context.progress());
    if (progress.batch().isEmpty()) {
      Onboarding parent = context.loadOnboarding();
      int left =
          (parent.getAggregates() == null ? 0 : parent.getAggregates().size()) - progress.cursor();
      if (left <= 0) {
        events.childrenCompleted(
            context.execution(),
            progress.count(State.SUCCEEDED),
            progress.count(State.FAILED),
            progress.count(State.SKIPPED));
        return StepOutcome.completed();
      }
      if (progress.mustWaitForNextBatch(Instant.now())) {
        return new StepOutcome.Waiting(progress.nextBatchAt());
      }
      change(
          context,
          saved ->
              saved.openBatch(Math.min(left, config.children().batchSize()), Instant.now()));
    }
    startNewChildren(context);
    checkStartedChildren(context);
    if (new AggregateProgress(context.progress()).open().findAny().isPresent()) {
      return new StepOutcome.Waiting(Instant.now().plus(config.children().pollInterval()));
    }
    Instant nextBatchAt = Instant.now().plus(config.children().batchDelay());
    change(context, saved -> saved.closeBatch(nextBatchAt));
    return new StepOutcome.Waiting(nextBatchAt);
  }

  private void startNewChildren(StepContext context) {
    new AggregateProgress(context.progress())
        .open()
        .filter(entry -> entry.state() == State.NEW && entry.isDue(Instant.now()))
        .forEach(entry -> start(context, entry));
  }

  private void start(StepContext context, Entry entry) {
    Onboarding parent = context.loadOnboarding();
    OnboardingAggregateOrchestratorInput input =
        onboardingMapper.mapToOnboardingAggregateOrchestratorInput(
            parent, parent.getAggregates().get(entry.index()));
    String childId =
        WorkflowIds.childOnboardingId(
            context.onboardingId(),
            input.getAggregate().getTaxCode(),
            input.getAggregate().getSubunitCode());
    try {
      if (!reuse(childId)) {
        if (alreadyDelegated(context, entry, input, childId)) {
          return;
        }
        create(context, input, childId);
      }
      changeEntry(context, entry, saved -> saved.childId(childId).state(State.STARTED));
    } catch (RuntimeException exception) {
      retryOrGiveUp(context, entry, childId, exception, State.FAILED);
    }
  }

  /** After a restart the child can already be there: it is never created twice. */
  private boolean reuse(String childId) {
    Optional<OnboardingRecord> child = onboardings.find(childId);
    child.flatMap(OnboardingRecord::command)
        .filter(Command::isReady)
        .ifPresent(command -> executions.enqueue(childId, command, Instant.now()));
    return child.isPresent();
  }

  /** When the check gives no answer the aggregate is skipped: better than a second delegation. */
  private boolean alreadyDelegated(
      StepContext context,
      Entry entry,
      OnboardingAggregateOrchestratorInput input,
      String childId) {
    try {
      if (!Boolean.parseBoolean(completionService.existsDelegation(input))) {
        return false;
      }
    } catch (RuntimeException exception) {
      retryOrGiveUp(context, entry, childId, exception, State.SKIPPED);
      return true;
    }
    changeEntry(context, entry, saved -> saved.state(State.SKIPPED));
    return true;
  }

  private void create(
      StepContext context, OnboardingAggregateOrchestratorInput input, String childId) {
    Onboarding child = onboardingMapper.mapToOnboarding(input);
    child.setId(childId);
    child.setTenantId(TenantContext.requiredTenant());
    child.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATE);
    child.setStatus(OnboardingStatus.PENDING);
    Instant now = Instant.now();
    Command command =
        Command.first(
            WorkflowIds.commandId(childId, CommandEvent.PROCESSING_REQUESTED),
            CommandEvent.PROCESSING_REQUESTED,
            OnboardingStatus.PENDING.name(),
            context.execution().correlationId(),
            now);
    onboardings.insertAssigned(
        child, plans.pin(child.getProductId(), WorkflowType.CONFIRMATION_AGGREGATE), command);
    executions.enqueue(childId, command, now);
  }

  private void retryOrGiveUp(
      StepContext context, Entry entry, String childId, RuntimeException exception, State state) {
    int failed = entry.attempts() + 1;
    if (FailureKind.of(exception).retryable() && failed < config.retry().maxAttempts()) {
      Instant retryAt = Instant.now().plus(Backoff.after(failed, config.retry()));
      changeEntry(context, entry, saved -> saved.retryAt(retryAt));
      return;
    }
    changeEntry(context, entry, saved -> saved.state(state));
    events.childFailed(
        context.execution(), entry.index(), childId, FailureKind.describe(exception));
  }

  private void checkStartedChildren(StepContext context) {
    AggregateProgress progress = new AggregateProgress(context.progress());
    boolean late =
        progress.batchStartedAt().plus(config.children().maxWait()).isBefore(Instant.now());
    progress
        .open()
        .filter(entry -> late || entry.state() == State.STARTED)
        .forEach(
            entry -> {
              State state = entry.state() == State.NEW ? State.NEW : outcome(entry.childId());
              if (state.isOpen() && late) {
                state = State.FAILED;
              }
              if (state != entry.state()) {
                State reached = state;
                changeEntry(context, entry, saved -> saved.state(reached));
              }
              if (state == State.FAILED) {
                events.childFailed(
                    context.execution(),
                    entry.index(),
                    entry.childId(),
                    late ? "NOT_COMPLETED_IN_TIME" : "NOT_COMPLETED");
              }
            });
  }

  /** A child that cannot be read yet is still running: the read can be older than its creation. */
  private State outcome(String childId) {
    String status = onboardings.find(childId).map(OnboardingRecord::status).orElse("");
    return switch (status) {
      case "COMPLETED" -> State.SUCCEEDED;
      case "FAILED", "REJECTED", "DELETED" -> State.FAILED;
      default ->
          executions
              .status(
                  WorkflowIds.executionId(
                      TenantContext.requiredTenant(),
                      childId,
                      WorkflowIds.commandId(childId, CommandEvent.PROCESSING_REQUESTED)))
              .filter(ExecutionStatus.NEEDS_REVIEW::equals)
              .map(review -> State.FAILED)
              .orElse(State.STARTED);
    };
  }

  private static void changeEntry(StepContext context, Entry entry, Consumer<Entry> change) {
    change(
        context,
        saved ->
            saved.batch().stream()
                .filter(current -> current.index() == entry.index())
                .forEach(change));
  }

  private static void change(StepContext context, Consumer<AggregateProgress> change) {
    context.updateProgress(
        saved -> {
          AggregateProgress progress = new AggregateProgress(saved);
          change.accept(progress);
          return progress.document();
        });
  }
}
