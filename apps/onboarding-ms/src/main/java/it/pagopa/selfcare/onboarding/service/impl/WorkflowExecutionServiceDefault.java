package it.pagopa.selfcare.onboarding.service.impl;

import static it.pagopa.selfcare.onboarding.util.ErrorMessage.WORKFLOW_COMMAND_CONFLICT;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.WORKFLOW_EFFECT_NOT_UNCERTAIN;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.WORKFLOW_INCIDENT_NOT_OPEN;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.WORKFLOW_INCIDENT_NOT_RESUMABLE;

import com.mongodb.client.model.Updates;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionsResponse;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.PendingCommand;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.WorkflowExecutionMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.repository.WorkflowExecutionRepository;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService;
import it.pagopa.selfcare.onboarding.util.ErrorMessage;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.owasp.encoder.Encode;

/**
 * The onboarding is always written before the execution, and only if its command was not resumed
 * after the incident: the first of two decisions wins. If the service stops in between, the
 * incident is still open and repeating the same decision completes it.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class WorkflowExecutionServiceDefault implements WorkflowExecutionService {

  private static final String CLOSED_BY_OPERATOR = "CLOSED_BY_OPERATOR";
  private static final String FAILED = OnboardingStatus.FAILED.name();
  private static final String UPDATED_AT = Onboarding.Fields.updatedAt.name();
  private static final Set<OnboardingStatus> ENDED =
      EnumSet.of(OnboardingStatus.COMPLETED, OnboardingStatus.REJECTED, OnboardingStatus.DELETED);

  private final OnboardingRepository onboardingRepository;
  private final WorkflowExecutionRepository executionRepository;
  private final TenantContext tenantContext;

  private enum Action {
    RESUME,
    CONFIRM_EFFECT,
    CLOSE
  }

  /** Execution stopped by an incident. */
  private record StoppedExecution(String onboardingId, String commandId, Document document) {

    Document incident() {
      return document.get(ExecutionFields.INCIDENT, Document.class);
    }

    Date openedAt() {
      return incident().getDate(ExecutionFields.OPENED_AT);
    }

    Date commandRecordedAt() {
      return incident().getDate(ExecutionFields.COMMAND_RECORDED_AT);
    }

    /** Path of a field of the progress of the failed step. */
    String progress(String field) {
      return ExecutionFields.step(
          incident().getString(ExecutionFields.STEP), ExecutionFields.PROGRESS + "." + field);
    }

    String uncertainRecipient() {
      return WorkflowExecutionMapper.uncertainRecipient(document);
    }
  }

  @Override
  public Uni<WorkflowExecutionsResponse> findExecutions(String onboardingId, int page, int size) {
    return executionRepository
        .find(onboardingId, page, size)
        .map(executions -> executions.stream().map(WorkflowExecutionMapper::toResponse).toList())
        .chain(
            items ->
                executionRepository
                    .count(onboardingId)
                    .map(count -> new WorkflowExecutionsResponse(count, items)));
  }

  @Override
  public Uni<Void> resume(String onboardingId, String commandId, OperatorDecision decision) {
    return audited(
        Action.RESUME,
        onboardingId,
        commandId,
        decision,
        findStopped(onboardingId, commandId)
            .chain(
                execution -> restart(execution, action(Action.RESUME, decision, execution), null)));
  }

  @Override
  public Uni<Void> confirmEffect(
      String onboardingId, String commandId, OperatorDecision decision) {
    return audited(
        Action.CONFIRM_EFFECT,
        onboardingId,
        commandId,
        decision,
        findStopped(onboardingId, commandId)
            .chain(
                execution ->
                    execution.uncertainRecipient() == null
                        ? conflict(WORKFLOW_EFFECT_NOT_UNCERTAIN, onboardingId)
                        : restart(
                            execution,
                            action(Action.CONFIRM_EFFECT, decision, execution),
                            Updates.push(
                                execution.progress(ExecutionFields.SENT),
                                execution.uncertainRecipient()))));
  }

  @Override
  public Uni<Void> close(String onboardingId, String commandId, OperatorDecision decision) {
    return audited(
        Action.CLOSE,
        onboardingId,
        commandId,
        decision,
        findStopped(onboardingId, commandId)
            .chain(
                execution ->
                    giveUp(execution)
                        .chain(
                            () ->
                                update(
                                    execution,
                                    closing(action(Action.CLOSE, decision, execution))))));
  }

  private Uni<StoppedExecution> findStopped(String onboardingId, String commandId) {
    return executionRepository
        .findByCommand(onboardingId, commandId)
        .onItem()
        .ifNull()
        .failWith(
            () ->
                new ResourceNotFoundException(
                    String.format(
                        "Workflow command %s not found on onboarding %s",
                        Encode.forJava(commandId), Encode.forJava(onboardingId))))
        .chain(
            document ->
                ExecutionStatus.NEEDS_REVIEW.name().equals(document.get(WorkflowFields.STATUS))
                    ? Uni.createFrom()
                        .item(new StoppedExecution(onboardingId, commandId, document))
                    : conflict(WORKFLOW_INCIDENT_NOT_OPEN, onboardingId));
  }

  // ---------------------------------------------------------------------------
  // Resume
  // ---------------------------------------------------------------------------

  /**
   * @param correction further change on the progress of the failed step, or null
   */
  private Uni<Void> restart(StoppedExecution execution, Document action, Bson correction) {
    List<Bson> changes = new ArrayList<>();
    changes.add(Updates.set(WorkflowFields.STATUS, ExecutionStatus.READY.name()));
    changes.add(Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, Instant.now()));
    changes.add(Updates.set(WorkflowFields.UPDATED_AT, Instant.now()));
    changes.add(Updates.set(ExecutionFields.ATTEMPTS, 0));
    changes.add(Updates.set(ExecutionFields.LEASE_EXPIRIES, 0));
    changes.add(Updates.unset(ExecutionFields.STARTED_AT));
    changes.add(Updates.unset(ExecutionFields.MISMATCH_SINCE));
    changes.add(Updates.unset(ExecutionFields.INCIDENT));
    changes.add(Updates.push(ExecutionFields.OPERATOR_ACTIONS, action));
    if (execution.uncertainRecipient() != null) {
      changes.add(Updates.unset(execution.progress(ExecutionFields.SENDING)));
    }
    if (correction != null) {
      changes.add(correction);
    }
    return restoreStatus(execution).chain(() -> update(execution, Updates.combine(changes)));
  }

  /**
   * Gives the onboarding the status it had when the command was accepted. The new time on the
   * command invalidates every write decided before: by the worker or by another operator.
   */
  private Uni<Void> restoreStatus(StoppedExecution execution) {
    return onboardingRepository
        .findById(execution.onboardingId())
        .chain(
            onboarding -> {
              if (!isWaitingFor(onboarding, execution)
                  || !CommandState.READY
                      .name()
                      .equals(onboarding.getPendingCommand().getState())) {
                return conflict(WORKFLOW_INCIDENT_NOT_RESUMABLE, execution.onboardingId());
              }
              PendingCommand command = onboarding.getPendingCommand();
              if (!Date.from(command.getRecordedAt()).equals(execution.commandRecordedAt())) {
                // Already resumed by a decision that stopped before changing the execution.
                return applied(
                    command.getRecordedStatus().equals(onboarding.getStatus().name()),
                    execution.onboardingId());
              }
              Document restored =
                  new Document(WorkflowFields.STATUS, command.getRecordedStatus())
                      .append(UPDATED_AT, LocalDateTime.now())
                      .append(
                          WorkflowFields.pendingCommand(WorkflowFields.RECORDED_AT),
                          Instant.now().truncatedTo(ChronoUnit.MILLIS));
              return onboardingRepository
                  .updateIf(
                      onboarding.getId(),
                      stoppedOn(command, execution),
                      new Document("$set", restored))
                  .chain(count -> applied(count > 0, execution.onboardingId()));
            });
  }

  // ---------------------------------------------------------------------------
  // Close
  // ---------------------------------------------------------------------------

  private Uni<Void> giveUp(StoppedExecution execution) {
    return onboardingRepository
        .findById(execution.onboardingId())
        .chain(
            onboarding -> {
              if (!isWaitingFor(onboarding, execution)
                  || ENDED.contains(onboarding.getStatus())) {
                return Uni.createFrom().voidItem();
              }
              Document failure =
                  new Document(
                          "$set",
                          new Document(WorkflowFields.STATUS, FAILED)
                              .append(UPDATED_AT, LocalDateTime.now()))
                      .append("$unset", new Document(WorkflowFields.PENDING_COMMAND, ""))
                      .append("$inc", new Document(WorkflowFields.REVISION, 1L));
              return onboardingRepository
                  .updateIf(
                      onboarding.getId(),
                      stoppedOn(onboarding.getPendingCommand(), execution),
                      failure)
                  .chain(count -> applied(count > 0, execution.onboardingId()));
            });
  }

  private static Bson closing(Document action) {
    return Updates.combine(
        Updates.set(WorkflowFields.STATUS, ExecutionStatus.SUPERSEDED.name()),
        Updates.set(WorkflowFields.UPDATED_AT, Instant.now()),
        Updates.set(ExecutionFields.CLOSED_AT, Instant.now()),
        Updates.set(ExecutionFields.CLOSE_REASON, CLOSED_BY_OPERATOR),
        Updates.unset(ExecutionFields.incident(ExecutionFields.FAILURE_PENDING)),
        Updates.push(ExecutionFields.OPERATOR_ACTIONS, action));
  }

  // ---------------------------------------------------------------------------
  // Shared
  // ---------------------------------------------------------------------------

  private Uni<Void> update(StoppedExecution execution, Bson change) {
    return executionRepository
        .updateIncident(
            execution.onboardingId(), execution.commandId(), execution.openedAt(), change)
        .chain(updated -> applied(updated, execution.onboardingId()));
  }

  private static Uni<Void> applied(boolean applied, String onboardingId) {
    return applied ? Uni.createFrom().voidItem() : conflict(WORKFLOW_COMMAND_CONFLICT, onboardingId);
  }

  private static boolean isWaitingFor(Onboarding onboarding, StoppedExecution execution) {
    return onboarding != null
        && WorkflowEngine.WORKER.name().equals(onboarding.getEngine())
        && onboarding.getPendingCommand() != null
        && execution.commandId().equals(onboarding.getPendingCommand().getCommandId());
  }

  /**
   * State left by the incident, before or after the worker writes {@code FAILED}. It does not match
   * a command resumed since then.
   */
  private static Document stoppedOn(PendingCommand command, StoppedExecution execution) {
    return new Document(WorkflowFields.ENGINE, WorkflowEngine.WORKER.name())
        .append(
            WorkflowFields.STATUS,
            new Document("$in", List.of(command.getRecordedStatus(), FAILED)))
        .append(WorkflowFields.REVISION, command.getExpectedRevision())
        .append(
            WorkflowFields.pendingCommand(WorkflowFields.COMMAND_ID), command.getCommandId())
        .append(
            WorkflowFields.pendingCommand(WorkflowFields.RECORDED_AT),
            execution.commandRecordedAt());
  }

  private static <T> Uni<T> conflict(ErrorMessage error, String onboardingId) {
    return Uni.createFrom()
        .failure(
            new ResourceConflictException(
                String.format(error.getMessage(), Encode.forJava(onboardingId)),
                error.getCode()));
  }

  // ---------------------------------------------------------------------------
  // Audit
  // ---------------------------------------------------------------------------

  private static Document action(
      Action action, OperatorDecision decision, StoppedExecution execution) {
    return new Document(ExecutionFields.ACTION, action.name())
        .append(ExecutionFields.OPERATOR_ID, decision.operatorId())
        .append(ExecutionFields.REASON, decision.reason())
        .append(ExecutionFields.PERFORMED_AT, Instant.now())
        .append(ExecutionFields.INCIDENT, execution.incident());
  }

  /** The reason is free text: it is stored with the execution and never logged. */
  private Uni<Void> audited(
      Action action,
      String onboardingId,
      String commandId,
      OperatorDecision decision,
      Uni<Void> outcome) {
    return outcome
        .invoke(() -> log(action, onboardingId, commandId, decision, "APPLIED"))
        .onFailure()
        .invoke(
            failure ->
                log(
                    action,
                    onboardingId,
                    commandId,
                    decision,
                    "REFUSED:" + failure.getClass().getSimpleName()));
  }

  private void log(
      Action action,
      String onboardingId,
      String commandId,
      OperatorDecision decision,
      String outcome) {
    log.info(
        "event=workflow_operator_action action={} tenant={} onboardingId={} commandId={} "
            + "operatorId={} outcome={}",
        action,
        tenantContext.requiredTenantId(),
        Encode.forJava(onboardingId),
        Encode.forJava(commandId),
        Encode.forJava(decision.operatorId()),
        outcome);
  }
}
