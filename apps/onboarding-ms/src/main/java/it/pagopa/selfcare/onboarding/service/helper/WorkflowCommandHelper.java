package it.pagopa.selfcare.onboarding.service.helper;

import static it.pagopa.selfcare.onboarding.util.ErrorMessage.ONBOARDING_NOT_PENDING;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.WORKFLOW_COMMAND_CONFLICT;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.controller.request.ApproveRequest;
import it.pagopa.selfcare.onboarding.controller.request.ReasonRequest;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.PendingCommand;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.repository.WorkflowExecutionRepository;
import it.pagopa.selfcare.onboarding.service.OrchestrationService;
import it.pagopa.selfcare.onboarding.util.QueryUtils;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Accepts the operations on the onboardings run by the worker. Each operation and its command are
 * saved in one conditional write; {@link #start} then hands the command over to the engine. If the
 * service stops in between, the worker finds the command on the onboarding and enqueues it.
 */
@Slf4j
@ApplicationScoped
public class WorkflowCommandHelper {

  private static final int COMMAND_SCHEMA_VERSION = 1;
  private static final int MAX_REJECTION_ATTEMPTS = 3;
  private static final Set<OnboardingStatus> NOT_REJECTABLE =
      EnumSet.of(OnboardingStatus.COMPLETED, OnboardingStatus.REJECTED, OnboardingStatus.DELETED);
  private static final Set<OnboardingStatus> WAITING_FOR_SIGNATURE =
      EnumSet.of(OnboardingStatus.PENDING, OnboardingStatus.PENDING_IN_REVIEW);
  private static final String SET = "$set";
  private static final String UNSET = "$unset";
  private static final String INCREMENT = "$inc";
  private static final String UPDATED_AT = Onboarding.Fields.updatedAt.name();

  private final OnboardingRepository onboardingRepository;
  private final WorkflowExecutionRepository executionRepository;
  private final OrchestrationService orchestrationService;
  private final Duration signatureLease;
  private final Duration pollInterval;
  private final Duration maxWait;

  public WorkflowCommandHelper(
      OnboardingRepository onboardingRepository,
      WorkflowExecutionRepository executionRepository,
      OrchestrationService orchestrationService,
      @ConfigProperty(name = "onboarding-ms.workflow.worker.signature-lease")
          Duration signatureLease,
      @ConfigProperty(name = "onboarding-ms.workflow.worker.poll-interval") Duration pollInterval,
      @ConfigProperty(name = "onboarding-ms.workflow.worker.max-wait") Duration maxWait) {
    this.onboardingRepository = onboardingRepository;
    this.executionRepository = executionRepository;
    this.orchestrationService = orchestrationService;
    this.signatureLease = signatureLease;
    this.pollInterval = pollInterval;
    this.maxWait = maxWait;
  }

  /**
   * @throws IllegalArgumentException when the engine is unknown: stop instead of using another one
   */
  public static boolean isRunByWorker(Onboarding onboarding) {
    return WorkflowEngine.fromMarker(onboarding.getEngine()) == WorkflowEngine.WORKER;
  }

  // ---------------------------------------------------------------------------
  // Start
  // ---------------------------------------------------------------------------

  /**
   * Starts the engine that owns the onboarding.
   *
   * @param timeoutSeconds how long to wait for the outcome, {@code null} not to wait. The accepted
   *     work continues after the deadline.
   */
  public Uni<Void> start(Onboarding onboarding, String timeoutSeconds) {
    if (!isRunByWorker(onboarding)) {
      return orchestrationService
          .triggerOrchestrationIfEnabled(onboarding.getId(), timeoutSeconds)
          .replaceWithVoid();
    }
    PendingCommand command = onboarding.getPendingCommand();
    if (command == null || !CommandState.READY.name().equals(command.getState())) {
      log.info("No command ready for onboarding {}: nothing to start", onboarding.getId());
      return Uni.createFrom().voidItem();
    }
    Uni<Void> enqueued = executionRepository.enqueue(onboarding.getId(), command);
    if (timeoutSeconds == null) {
      return enqueued;
    }
    Duration requested = Duration.ofSeconds(Long.parseLong(timeoutSeconds));
    Duration wait = requested.compareTo(maxWait) < 0 ? requested : maxWait;
    return enqueued.chain(
        () -> waitForOutcome(onboarding.getId(), command.getCommandId(), Instant.now().plus(wait)));
  }

  private Uni<Void> waitForOutcome(String onboardingId, String commandId, Instant deadline) {
    return executionRepository
        .findStatus(onboardingId, commandId)
        .onItem()
        .transformToUni(
            status -> {
              if (status == ExecutionStatus.NEEDS_REVIEW) {
                return Uni.createFrom()
                    .failure(
                        new IllegalStateException(
                            "Workflow command " + commandId + " stopped with an incident"));
              }
              boolean closed = status != null && status.isClosed();
              if (closed || Instant.now().plus(pollInterval).isAfter(deadline)) {
                log.info("Workflow command {} is {} after the wait", commandId, status);
                return Uni.createFrom().voidItem();
              }
              return Uni.createFrom()
                  .voidItem()
                  .onItem()
                  .delayIt()
                  .by(pollInterval)
                  .chain(() -> waitForOutcome(onboardingId, commandId, deadline));
            });
  }

  // ---------------------------------------------------------------------------
  // Creation
  // ---------------------------------------------------------------------------

  /** Sets the first command of an onboarding that is not saved yet. */
  void recordFirstCommand(Onboarding onboarding, CommandState state) {
    CommandEvent event =
        switch (onboarding.getStatus()) {
          case REQUEST -> CommandEvent.REQUEST_SUBMITTED;
          case PENDING -> CommandEvent.PROCESSING_REQUESTED;
          case REQUESTING -> null;
          default ->
              throw new IllegalStateException(
                  "An onboarding cannot start in status " + onboarding.getStatus());
        };
    if (event != null) {
      onboarding.setPendingCommand(
          newCommand(
              onboarding,
              WorkflowIds.commandId(onboarding.getId(), event),
              event,
              state,
              onboarding.getStatus(),
              onboarding.getRevision()));
    }
  }

  // ---------------------------------------------------------------------------
  // Approval, rejection and document gate
  // ---------------------------------------------------------------------------

  /** Records the approval. Repeating the same approval has no further effect. */
  public Uni<Void> recordApproval(Onboarding onboarding, ApproveRequest request) {
    if (StringUtils.isBlank(request.getUserUid())) {
      return Uni.createFrom()
          .failure(
              new InvalidRequestException(
                  String.format(
                      "The user approving onboarding %s is required", onboarding.getId())));
    }
    PendingCommand command =
        newCommand(
            onboarding,
            WorkflowIds.commandId(onboarding.getId(), CommandEvent.APPROVAL_RECORDED),
            CommandEvent.APPROVAL_RECORDED,
            CommandState.READY,
            onboarding.getStatus(),
            onboarding.getRevision());
    Document changes = new Document(QueryUtils.createMapForOnboardingApprove(request));
    return accept(onboarding, command, changes, noOtherCommand(onboarding))
        .chain(
            accepted -> {
              if (Boolean.TRUE.equals(accepted)) {
                return Uni.createFrom().voidItem();
              }
              return onboardingRepository
                  .findById(onboarding.getId())
                  .onItem()
                  .transformToUni(
                      current ->
                          current != null && isRecorded(current, command.getCommandId())
                              ? alreadyRecorded(onboarding, current)
                              : conflict(onboarding));
            });
  }

  /**
   * Rejects the onboarding and replaces the pending command, if any. A transition in progress can
   * change the onboarding at the same time: in that case the rejection is tried again on the new
   * status.
   */
  public Uni<Void> recordRejection(Onboarding onboarding, ReasonRequest reason) {
    return recordRejection(onboarding, reason, 1);
  }

  private Uni<Void> recordRejection(Onboarding onboarding, ReasonRequest reason, int attempt) {
    String commandId = WorkflowIds.commandId(onboarding.getId(), CommandEvent.REJECTION_RECORDED);
    if (isRecorded(onboarding, commandId)) {
      return Uni.createFrom().voidItem();
    }
    if (NOT_REJECTABLE.contains(onboarding.getStatus())) {
      return Uni.createFrom()
          .failure(
              new InvalidRequestException(
                  String.format(
                      "Onboarding with id %s is %s!", onboarding.getId(), onboarding.getStatus())));
    }
    long revision = onboarding.getRevision() + 1;
    PendingCommand command =
        newCommand(
            onboarding,
            commandId,
            CommandEvent.REJECTION_RECORDED,
            CommandState.READY,
            OnboardingStatus.REJECTED,
            revision);
    Document changes =
        new Document(
            QueryUtils.createMapForOnboardingReject(reason, OnboardingStatus.REJECTED.name()));
    return accept(onboarding, command, changes, unchanged(onboarding))
        .chain(
            accepted -> {
              if (Boolean.TRUE.equals(accepted)) {
                return Uni.createFrom().voidItem();
              }
              if (attempt >= MAX_REJECTION_ATTEMPTS) {
                return conflict(onboarding);
              }
              return onboardingRepository
                  .findById(onboarding.getId())
                  .onItem()
                  .ifNull()
                  .failWith(
                      () -> new InvalidRequestException("Onboarding not found: " + onboarding.getId()))
                  .chain(
                      current ->
                          recordRejection(current, reason, attempt + 1)
                              .invoke(() -> copyWorkflowState(current, onboarding)));
            });
  }

  /**
   * Moves an onboarding with all its documents from {@code REQUESTING} to {@code REQUEST}. Does
   * nothing when another request already did it.
   */
  public Uni<Void> recordSubmission(Onboarding onboarding) {
    PendingCommand command =
        newCommand(
            onboarding,
            WorkflowIds.commandId(onboarding.getId(), CommandEvent.REQUEST_SUBMITTED),
            CommandEvent.REQUEST_SUBMITTED,
            CommandState.READY,
            OnboardingStatus.REQUEST,
            onboarding.getRevision() + 1);
    Document changes =
        new Document(WorkflowFields.STATUS, OnboardingStatus.REQUEST.name())
            .append(UPDATED_AT, LocalDateTime.now());
    return accept(onboarding, command, changes, noOtherCommand(onboarding)).replaceWithVoid();
  }

  // ---------------------------------------------------------------------------
  // Signature
  // ---------------------------------------------------------------------------

  /**
   * Checks whether the signature can be accepted now.
   *
   * @param collectedSignatures signatures already on the document
   * @return {@code true} when the document was already uploaded by a previous attempt that did not
   *     record it. The signature is then recorded without another upload.
   */
  public Uni<Boolean> resumeSignature(Onboarding onboarding, int collectedSignatures) {
    if (!WAITING_FOR_SIGNATURE.contains(onboarding.getStatus())) {
      return Uni.createFrom()
          .failure(
              new InvalidRequestException(
                  String.format(
                      ONBOARDING_NOT_PENDING.getMessage(),
                      onboarding.getId(),
                      onboarding.getStatus()),
                  ONBOARDING_NOT_PENDING.getCode()));
    }
    PendingCommand pending = onboarding.getPendingCommand();
    if (pending == null) {
      return Uni.createFrom().item(false);
    }
    if (CommandState.PREPARING.name().equals(pending.getState())
        && CommandEvent.SIGNATURE_RECORDED.name().equals(pending.getEvent())) {
      if (isSignature(onboarding, pending, collectedSignatures)) {
        return confirmPrepared(onboarding).replaceWith(true);
      }
      boolean expired = pending.getRecordedAt().plus(signatureLease).isBefore(Instant.now());
      if (expired && isSignature(onboarding, pending, collectedSignatures + 1)) {
        return Uni.createFrom().item(false);
      }
    }
    return start(onboarding, null).chain(() -> conflict(onboarding));
  }

  private static boolean isSignature(Onboarding onboarding, PendingCommand command, int step) {
    return step > 0
        && WorkflowIds.signatureCommandId(onboarding.getId(), step).equals(command.getCommandId());
  }

  /** Reserves the signature before its document is uploaded. Only one request can hold it. */
  public Uni<Void> prepareSignature(Onboarding onboarding, int signingStep) {
    PendingCommand abandoned = onboarding.getPendingCommand();
    PendingCommand command =
        newCommand(
            onboarding,
            WorkflowIds.signatureCommandId(onboarding.getId(), signingStep),
            CommandEvent.SIGNATURE_RECORDED,
            CommandState.PREPARING,
            onboarding.getStatus(),
            onboarding.getRevision());
    Document condition =
        abandoned == null ? noOtherCommand(onboarding) : samePreparation(onboarding, abandoned);
    return accept(onboarding, command, new Document(), condition)
        .chain(
            accepted ->
                Boolean.TRUE.equals(accepted)
                    ? Uni.createFrom().voidItem()
                    : conflict(onboarding));
  }

  /** Marks the command as ready: its document is stored. */
  public Uni<Void> confirmPrepared(Onboarding onboarding) {
    PendingCommand command = onboarding.getPendingCommand();
    if (command == null || CommandState.READY.name().equals(command.getState())) {
      return Uni.createFrom().voidItem();
    }
    return onboardingRepository
        .updateIf(
            onboarding.getId(),
            samePreparation(onboarding, command),
            new Document(
                SET,
                new Document(
                    WorkflowFields.pendingCommand(WorkflowFields.STATE),
                    CommandState.READY.name())))
        .chain(
            count -> {
              if (count == 0) {
                return conflict(onboarding);
              }
              command.setState(CommandState.READY.name());
              return Uni.createFrom().voidItem();
            });
  }

  /** Releases a signature refused by document-ms, so that it can be sent again. */
  public Uni<Void> discardPrepared(Onboarding onboarding) {
    return onboardingRepository
        .updateIf(
            onboarding.getId(),
            samePreparation(onboarding, onboarding.getPendingCommand()),
            new Document(UNSET, new Document(WorkflowFields.PENDING_COMMAND, "")))
        .invoke(() -> onboarding.setPendingCommand(null))
        .replaceWithVoid();
  }

  // ---------------------------------------------------------------------------
  // Status set outside the workflow
  // ---------------------------------------------------------------------------

  /**
   * Update that sets a status outside the workflow, for example a deletion. The worker finds a
   * different revision and closes its transition without writing the onboarding.
   */
  public static Document statusOverride(Onboarding onboarding, Map<String, Object> changes) {
    Document update = QueryUtils.buildUpdateDocument(changes);
    if (isRunByWorker(onboarding)) {
      update.append(INCREMENT, new Document(WorkflowFields.REVISION, 1L));
      update.append(UNSET, new Document(WorkflowFields.PENDING_COMMAND, ""));
    }
    return update;
  }

  // ---------------------------------------------------------------------------
  // Conditional writes
  // ---------------------------------------------------------------------------

  /**
   * Saves the operation and its command in one write.
   *
   * @return {@code false} when the onboarding no longer matches the condition
   */
  private Uni<Boolean> accept(
      Onboarding onboarding, PendingCommand command, Document changes, Document condition) {
    Document update =
        new Document(
            SET, new Document(changes).append(WorkflowFields.PENDING_COMMAND, toDocument(command)));
    long increment = command.getExpectedRevision() - onboarding.getRevision();
    if (increment > 0) {
      update.append(INCREMENT, new Document(WorkflowFields.REVISION, increment));
    }
    return closeLastApplied(onboarding)
        .chain(() -> onboardingRepository.updateIf(onboarding.getId(), condition, update))
        .map(
            count -> {
              if (count == 0) {
                return false;
              }
              onboarding.setPendingCommand(command);
              onboarding.setRevision(command.getExpectedRevision());
              onboarding.setStatus(OnboardingStatus.valueOf(command.getRecordedStatus()));
              return true;
            });
  }

  /**
   * The marker of the last applied command is about to be replaced: close its execution first, or
   * the worker could no longer tell that it was applied.
   */
  private Uni<Void> closeLastApplied(Onboarding onboarding) {
    return onboarding.getLastAppliedCommandId() == null
        ? Uni.createFrom().voidItem()
        : executionRepository.closeApplied(
            onboarding.getId(), onboarding.getLastAppliedCommandId());
  }

  private static Document unchanged(Onboarding onboarding) {
    return new Document(WorkflowFields.STATUS, onboarding.getStatus().name())
        .append(WorkflowFields.ENGINE, WorkflowEngine.WORKER.name())
        .append(WorkflowFields.REVISION, onboarding.getRevision());
  }

  private static Document noOtherCommand(Onboarding onboarding) {
    return unchanged(onboarding).append(WorkflowFields.PENDING_COMMAND, null);
  }

  private static Document samePreparation(Onboarding onboarding, PendingCommand command) {
    return unchanged(onboarding)
        .append(WorkflowFields.pendingCommand(WorkflowFields.COMMAND_ID), command.getCommandId())
        .append(
            WorkflowFields.pendingCommand(WorkflowFields.STATE), CommandState.PREPARING.name())
        .append(
            WorkflowFields.pendingCommand(WorkflowFields.RECORDED_AT), command.getRecordedAt());
  }

  private static boolean isRecorded(Onboarding onboarding, String commandId) {
    return commandId.equals(onboarding.getLastAppliedCommandId())
        || (onboarding.getPendingCommand() != null
            && commandId.equals(onboarding.getPendingCommand().getCommandId()));
  }

  private static Uni<Void> alreadyRecorded(Onboarding onboarding, Onboarding current) {
    log.info("Command already recorded for onboarding {}", onboarding.getId());
    copyWorkflowState(current, onboarding);
    return Uni.createFrom().voidItem();
  }

  private static void copyWorkflowState(Onboarding source, Onboarding target) {
    target.setStatus(source.getStatus());
    target.setRevision(source.getRevision());
    target.setPendingCommand(source.getPendingCommand());
    target.setLastAppliedCommandId(source.getLastAppliedCommandId());
  }

  private static <T> Uni<T> conflict(Onboarding onboarding) {
    return Uni.createFrom()
        .failure(
            new ResourceConflictException(
                String.format(WORKFLOW_COMMAND_CONFLICT.getMessage(), onboarding.getId()),
                WORKFLOW_COMMAND_CONFLICT.getCode()));
  }

  // ---------------------------------------------------------------------------
  // Command
  // ---------------------------------------------------------------------------

  private static PendingCommand newCommand(
      Onboarding onboarding,
      String commandId,
      CommandEvent event,
      CommandState state,
      OnboardingStatus recordedStatus,
      long expectedRevision) {
    PendingCommand command = new PendingCommand();
    command.setSchemaVersion(COMMAND_SCHEMA_VERSION);
    command.setCommandId(commandId);
    command.setEvent(event.name());
    command.setState(state.name());
    command.setExpectedRevision(expectedRevision);
    command.setRecordedStatus(recordedStatus.name());
    command.setCorrelationId(correlationId());
    command.setRecordedAt(Instant.now().truncatedTo(ChronoUnit.MILLIS));
    return command;
  }

  private static String correlationId() {
    SpanContext span = Span.current().getSpanContext();
    return span.isValid() ? span.getTraceId() : UUID.randomUUID().toString();
  }

  private static Document toDocument(PendingCommand command) {
    return new Document(WorkflowFields.SCHEMA_VERSION, command.getSchemaVersion())
        .append(WorkflowFields.COMMAND_ID, command.getCommandId())
        .append(WorkflowFields.EVENT, command.getEvent())
        .append(WorkflowFields.STATE, command.getState())
        .append(WorkflowFields.EXPECTED_REVISION, command.getExpectedRevision())
        .append(WorkflowFields.RECORDED_STATUS, command.getRecordedStatus())
        .append(WorkflowFields.CORRELATION_ID, command.getCorrelationId())
        .append(WorkflowFields.RECORDED_AT, command.getRecordedAt());
  }
}
