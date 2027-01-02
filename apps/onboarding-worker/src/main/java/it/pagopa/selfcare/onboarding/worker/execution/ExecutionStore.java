package it.pagopa.selfcare.onboarding.worker.execution;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.UpdateOptions;
import com.mongodb.client.model.Updates;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowValue;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import it.pagopa.selfcare.workflow.execution.StepStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.conversions.Bson;

/**
 * Queue and technical history of the commands.
 *
 * <p>Every write of a running execution is accepted only while the caller holds its lease, checked
 * by owner and generation in the same operation.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class ExecutionStore {

  private static final List<String> LEASED =
      List.of(ExecutionStatus.RUNNING.name(), ExecutionStatus.COMMITTING.name());
  private static final List<String> WAITING =
      List.of(
          ExecutionStatus.READY.name(),
          ExecutionStatus.RETRY_WAIT.name(),
          ExecutionStatus.WAITING_CHILDREN.name());
  private static final String SCAN_POSITION = "position";

  private final TenantCollections collections;

  /** Adds the execution of a command. Returns false when it is already there. */
  public boolean enqueue(String onboardingId, Command command, Instant now) {
    return insert(
        newExecution(onboardingId, command, now)
            .append(WorkflowFields.STATUS, ExecutionStatus.READY.name())
            .append(WorkflowFields.NEXT_ATTEMPT_AT, now));
  }

  /** Adds an execution that needs an operator before it can start. */
  public boolean enqueueForReview(
      String onboardingId,
      Command command,
      IncidentCause cause,
      String step,
      String error,
      Instant now) {
    return insert(
        newExecution(onboardingId, command, now)
            .append(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name())
            .append(ExecutionFields.INCIDENT, incident(command, cause, step, 0, error, now)));
  }

  /**
   * Takes an expired lease or the oldest due work. An expired lease comes first and keeps its
   * status, so that an interrupted commit is completed.
   */
  public Optional<Execution> claim(String owner, Instant now, Duration lease) {
    Bson leaseUpdate =
        Updates.combine(
            Updates.set(ExecutionFields.LEASE_OWNER, owner),
            Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, now.plus(lease)),
            Updates.set(WorkflowFields.UPDATED_AT, now),
            Updates.inc(ExecutionFields.LEASE_GENERATION, 1L));
    return claim(
            LEASED,
            now,
            Updates.combine(leaseUpdate, Updates.inc(ExecutionFields.LEASE_EXPIRIES, 1)))
        .or(
            () ->
                claim(
                    WAITING,
                    now,
                    Updates.combine(
                        leaseUpdate,
                        Updates.set(WorkflowFields.STATUS, ExecutionStatus.RUNNING.name()))));
  }

  private Optional<Execution> claim(List<String> statuses, Instant now, Bson update) {
    return Optional.ofNullable(
            collections
                .executions()
                .findOneAndUpdate(
                    Filters.and(
                        tenant(),
                        Filters.in(WorkflowFields.STATUS, statuses),
                        Filters.lte(WorkflowFields.NEXT_ATTEMPT_AT, now)),
                    update,
                    new FindOneAndUpdateOptions()
                        .sort(Sorts.ascending(WorkflowFields.NEXT_ATTEMPT_AT))
                        .returnDocument(ReturnDocument.AFTER)))
        .map(Execution::new);
  }

  public void renew(Execution execution, Instant now, Duration lease) {
    update(execution, now, Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, now.plus(lease)));
  }

  /** Starts the clock of the transition. What was recorded by an earlier run is kept. */
  public Execution start(Execution execution, boolean activatedAtPresent, Instant now) {
    List<Bson> updates = new ArrayList<>();
    if (execution.startedAt().isEmpty()) {
      updates.add(Updates.set(ExecutionFields.STARTED_AT, now));
    }
    if (!execution.document().containsKey(ExecutionFields.ACTIVATED_AT_PRESENT)) {
      updates.add(Updates.set(ExecutionFields.ACTIVATED_AT_PRESENT, activatedAtPresent));
    }
    if (execution.mismatchSince().isPresent()) {
      updates.add(Updates.unset(ExecutionFields.MISMATCH_SINCE));
    }
    return updates.isEmpty() ? execution : update(execution, now, updates.toArray(Bson[]::new));
  }

  /**
   * @param plan null for work that is not described by a plan
   */
  public Execution begin(
      Execution execution, PinnedPlan plan, PlannedTransition transition, Instant now) {
    List<Bson> updates = new ArrayList<>();
    if (plan != null) {
      updates.add(Updates.set(WorkflowFields.PLAN_SOURCE, plan.source()));
      updates.add(Updates.set(WorkflowFields.DEFINITION_ID, plan.definitionId()));
      updates.add(Updates.set(WorkflowFields.DEFINITION_VERSION, plan.definitionVersion()));
    }
    updates.add(Updates.set(ExecutionFields.TRANSITION, transition.toDocument()));
    updates.add(resetCounters());
    return update(execution, now, updates.toArray(Bson[]::new));
  }

  public Execution completeStep(
      Execution execution,
      StepCode code,
      Map<WorkflowValue, String> outputs,
      Attempt attempt,
      Instant now) {
    Document values = new Document();
    outputs.forEach((value, content) -> values.append(value.key(), content));
    return update(
        execution,
        now,
        stepStatus(code, StepStatus.SUCCEEDED),
        Updates.set(ExecutionFields.step(code, ExecutionFields.OUTPUTS), values),
        resetCounters(),
        history(attempt));
  }

  public Execution skipStep(Execution execution, StepCode code, Instant now) {
    return update(execution, now, stepStatus(code, StepStatus.SKIPPED), resetCounters());
  }

  public Execution failOptionalStep(
      Execution execution, StepCode code, Attempt attempt, Instant now) {
    return update(
        execution,
        now,
        stepStatus(code, StepStatus.FAILED),
        Updates.set(ExecutionFields.step(code, ExecutionFields.ERROR), attempt.error()),
        resetCounters(),
        history(attempt));
  }

  public Execution saveProgress(
      Execution execution, StepCode code, Document progress, Instant now) {
    return update(
        execution, now, Updates.set(ExecutionFields.step(code, ExecutionFields.PROGRESS), progress));
  }

  public void retryLater(
      Execution execution, Attempt attempt, Instant nextAttemptAt, Instant now) {
    update(
        execution,
        now,
        Updates.set(WorkflowFields.STATUS, ExecutionStatus.RETRY_WAIT.name()),
        Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, nextAttemptAt),
        Updates.unset(ExecutionFields.LEASE_OWNER),
        Updates.inc(ExecutionFields.ATTEMPTS, 1),
        history(attempt));
  }

  /** Looks at the onboarding again later, without counting an attempt. */
  public void confirmMismatchLater(Execution execution, Instant nextAttemptAt, Instant now) {
    update(
        execution,
        now,
        Updates.set(WorkflowFields.STATUS, ExecutionStatus.RETRY_WAIT.name()),
        Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, nextAttemptAt),
        Updates.set(ExecutionFields.MISMATCH_SINCE, execution.mismatchSince().orElse(now)),
        Updates.unset(ExecutionFields.LEASE_OWNER));
  }

  /** The time spent waiting does not count for the maximum duration of the transition. */
  public void waitForChildren(Execution execution, Instant until, Instant now) {
    update(
        execution,
        now,
        Updates.set(WorkflowFields.STATUS, ExecutionStatus.WAITING_CHILDREN.name()),
        Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, until),
        Updates.set(ExecutionFields.STARTED_AT, now),
        Updates.unset(ExecutionFields.LEASE_OWNER),
        resetCounters());
  }

  public Execution committing(Execution execution, Instant now) {
    return update(
        execution, now, Updates.set(WorkflowFields.STATUS, ExecutionStatus.COMMITTING.name()));
  }

  /**
   * @param reason sanitized explanation, null when the command was applied
   */
  public void close(Execution execution, ExecutionStatus status, String reason, Instant now) {
    List<Bson> updates = closing(status, reason, now);
    updates.add(Updates.unset(ExecutionFields.LEASE_OWNER));
    update(execution, now, updates.toArray(Bson[]::new));
  }

  /**
   * @param command null when the onboarding is not waiting for this execution
   * @param attempt null when the incident does not come from an attempt
   */
  public Execution openIncident(
      Execution execution,
      Command command,
      IncidentCause cause,
      String step,
      int attempts,
      String error,
      Attempt attempt,
      Instant now) {
    List<Bson> updates = new ArrayList<>();
    updates.add(Updates.set(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name()));
    updates.add(
        Updates.set(
            ExecutionFields.INCIDENT, incident(command, cause, step, attempts, error, now)));
    updates.add(Updates.unset(WorkflowFields.NEXT_ATTEMPT_AT));
    updates.add(Updates.unset(ExecutionFields.LEASE_OWNER));
    if (attempt != null) {
      updates.add(history(attempt));
    }
    return update(execution, now, updates.toArray(Bson[]::new));
  }

  /** This incident is now visible on the onboarding, or it did not need to be. */
  public void failureReported(Execution stopped, Instant now) {
    collections
        .executions()
        .updateOne(
            Filters.and(
                byId(stopped.id()),
                Filters.eq(
                    ExecutionFields.incident(ExecutionFields.OPENED_AT),
                    stopped.incidentOpenedAt())),
            Updates.combine(
                Updates.unset(ExecutionFields.incident(ExecutionFields.FAILURE_PENDING)),
                Updates.set(WorkflowFields.UPDATED_AT, now)));
  }

  /** Gives the work back at shutdown, without counting an attempt or an expired lease. */
  public void release(Execution execution, Instant now) {
    update(
        execution,
        now,
        Updates.set(WorkflowFields.STATUS, ExecutionStatus.READY.name()),
        Updates.set(WorkflowFields.NEXT_ATTEMPT_AT, now),
        Updates.unset(ExecutionFields.LEASE_OWNER));
  }

  /** Closes the incidents of an onboarding that has been rejected in the meantime. */
  public void closeReviews(String onboardingId, String reason, Instant now) {
    List<Bson> updates = closing(ExecutionStatus.SUPERSEDED, reason, now);
    updates.add(Updates.set(WorkflowFields.UPDATED_AT, now));
    updates.add(Updates.unset(ExecutionFields.incident(ExecutionFields.FAILURE_PENDING)));
    collections
        .executions()
        .updateMany(
            Filters.and(
                tenant(),
                Filters.eq(WorkflowFields.ONBOARDING_ID, onboardingId),
                Filters.eq(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name())),
            Updates.combine(updates));
  }

  public Optional<ExecutionStatus> status(String executionId) {
    return Optional.ofNullable(
            collections
                .executions()
                .find(byId(executionId))
                .projection(Projections.include(WorkflowFields.STATUS))
                .first())
        .map(document -> ExecutionStatus.valueOf(document.getString(WorkflowFields.STATUS)));
  }

  /** Executions that are not there are not in the result. */
  public Map<String, ExecutionStatus> statuses(Collection<String> executionIds) {
    Map<String, ExecutionStatus> found = new HashMap<>();
    collections
        .executions()
        .find(Filters.and(tenant(), Filters.in(ExecutionFields.ID, executionIds)))
        .projection(Projections.include(WorkflowFields.STATUS))
        .forEach(
            document ->
                found.put(
                    document.getString(ExecutionFields.ID),
                    ExecutionStatus.valueOf(document.getString(WorkflowFields.STATUS))));
    return found;
  }

  /** Incidents saved by a worker that stopped before writing {@code FAILED}. */
  public List<Execution> unreportedFailures(int limit) {
    return collections
        .executions()
        .find(
            Filters.and(
                tenant(),
                Filters.eq(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name()),
                Filters.eq(ExecutionFields.incident(ExecutionFields.FAILURE_PENDING), true)))
        .limit(limit)
        .map(Execution::new)
        .into(new ArrayList<>());
  }

  public Map<ExecutionStatus, Long> openByStatus() {
    Map<ExecutionStatus, Long> counts = new EnumMap<>(ExecutionStatus.class);
    for (ExecutionStatus status : ExecutionStatus.values()) {
      if (!status.isClosed()) {
        counts.put(
            status,
            collections
                .executions()
                .countDocuments(
                    Filters.and(tenant(), Filters.eq(WorkflowFields.STATUS, status.name()))));
      }
    }
    return counts;
  }

  /** Due time of the oldest execution that nobody has taken yet. */
  public Optional<Instant> oldestDue(Instant now) {
    return Optional.ofNullable(
            collections
                .executions()
                .find(
                    Filters.and(
                        tenant(),
                        Filters.in(WorkflowFields.STATUS, WAITING),
                        Filters.lte(WorkflowFields.NEXT_ATTEMPT_AT, now)))
                .sort(Sorts.ascending(WorkflowFields.NEXT_ATTEMPT_AT))
                .projection(Projections.include(WorkflowFields.NEXT_ATTEMPT_AT))
                .first())
        .map(document -> document.getDate(WorkflowFields.NEXT_ATTEMPT_AT).toInstant());
  }

  /** The position lives next to the queue. Without a status it can never be claimed. */
  public Optional<Instant> scanPosition() {
    return Optional.ofNullable(collections.executions().find(byId(positionId())).first())
        .map(document -> document.getDate(SCAN_POSITION))
        .map(Date::toInstant);
  }

  public void saveScanPosition(Instant position, Instant now) {
    collections
        .executions()
        .updateOne(
            byId(positionId()),
            Updates.combine(
                Updates.max(SCAN_POSITION, position), Updates.set(WorkflowFields.UPDATED_AT, now)),
            new UpdateOptions().upsert(true));
  }

  private static String positionId() {
    return TenantContext.requiredTenant() + ":recovery-scan";
  }

  private Execution update(Execution execution, Instant now, Bson... updates) {
    List<Bson> all = new ArrayList<>(List.of(updates));
    all.add(Updates.set(WorkflowFields.UPDATED_AT, now));
    Document updated =
        collections
            .executions()
            .findOneAndUpdate(
                Filters.and(
                    byId(execution.id()),
                    Filters.eq(ExecutionFields.LEASE_OWNER, execution.leaseOwner()),
                    Filters.eq(ExecutionFields.LEASE_GENERATION, execution.leaseGeneration())),
                Updates.combine(all),
                new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
    if (updated == null) {
      throw new LeaseLostException(execution.id());
    }
    return new Execution(updated);
  }

  private boolean insert(Document execution) {
    try {
      collections.executions().insertOne(execution);
      return true;
    } catch (MongoWriteException exception) {
      if (exception.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) {
        return false;
      }
      throw exception;
    }
  }

  private static Document newExecution(String onboardingId, Command command, Instant now) {
    String tenantId = TenantContext.requiredTenant();
    return new Document(
            ExecutionFields.ID, WorkflowIds.executionId(tenantId, onboardingId, command.id()))
        .append(WorkflowFields.TENANT_ID, tenantId)
        .append(WorkflowFields.ONBOARDING_ID, onboardingId)
        .append(WorkflowFields.COMMAND_ID, command.id())
        .append(WorkflowFields.EVENT, command.event())
        .append(WorkflowFields.CORRELATION_ID, command.correlationId())
        .append(WorkflowFields.CREATED_AT, now)
        .append(WorkflowFields.UPDATED_AT, now);
  }

  private static Document incident(
      Command command, IncidentCause cause, String step, int attempts, String error, Instant now) {
    Document incident =
        new Document(ExecutionFields.CAUSE, cause.name())
            .append(ExecutionFields.STEP, step)
            .append(ExecutionFields.ATTEMPTS, attempts)
            .append(ExecutionFields.OPENED_AT, now)
            .append(ExecutionFields.ERROR, error);
    if (command != null) {
      incident.append(ExecutionFields.COMMAND_RECORDED_AT, command.recordedAt());
      if (cause.failsOnboarding()) {
        incident.append(ExecutionFields.FAILURE_PENDING, true);
      }
    }
    return incident;
  }

  private static List<Bson> closing(ExecutionStatus status, String reason, Instant now) {
    List<Bson> updates = new ArrayList<>();
    updates.add(Updates.set(WorkflowFields.STATUS, status.name()));
    updates.add(Updates.set(ExecutionFields.CLOSED_AT, now));
    updates.add(Updates.unset(WorkflowFields.NEXT_ATTEMPT_AT));
    if (reason != null) {
      updates.add(Updates.set(ExecutionFields.CLOSE_REASON, reason));
    }
    return updates;
  }

  private static Bson resetCounters() {
    return Updates.combine(
        Updates.set(ExecutionFields.ATTEMPTS, 0), Updates.set(ExecutionFields.LEASE_EXPIRIES, 0));
  }

  private static Bson stepStatus(StepCode code, StepStatus status) {
    return Updates.set(ExecutionFields.step(code, WorkflowFields.STATUS), status.name());
  }

  private static Bson history(Attempt attempt) {
    return Updates.push(ExecutionFields.HISTORY, attempt.toDocument());
  }

  private static Bson byId(String executionId) {
    return Filters.and(tenant(), Filters.eq(ExecutionFields.ID, executionId));
  }

  private static Bson tenant() {
    return Filters.eq(WorkflowFields.TENANT_ID, TenantContext.requiredTenant());
  }
}
