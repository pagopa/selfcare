package it.pagopa.selfcare.onboarding.repository;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import io.quarkus.mongodb.FindOptions;
import io.quarkus.mongodb.panache.common.MongoDatabaseResolver;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.entity.PendingCommand;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.conversions.Bson;

/**
 * Queue of the worker. onboarding-ms adds executions, reads them, closes those already applied and
 * records the decisions of the operators on the open incidents. The rest belongs to the worker.
 */
@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = {@Inject})
public class WorkflowExecutionRepository {

  private static final String ID = "_id";

  private final ReactiveMongoClient mongoClient;
  private final MongoDatabaseResolver databaseResolver;
  private final TenantContext tenantContext;

  /** Adds the execution of a command. Does nothing when it is already there. */
  public Uni<Void> enqueue(String onboardingId, PendingCommand command) {
    String tenantId = tenantContext.requiredTenantId();
    Instant now = Instant.now();
    Document execution =
        new Document(ID, WorkflowIds.executionId(tenantId, onboardingId, command.getCommandId()))
            .append(WorkflowFields.TENANT_ID, tenantId)
            .append(WorkflowFields.ONBOARDING_ID, onboardingId)
            .append(WorkflowFields.COMMAND_ID, command.getCommandId())
            .append(WorkflowFields.EVENT, command.getEvent())
            .append(WorkflowFields.CORRELATION_ID, command.getCorrelationId())
            .append(WorkflowFields.STATUS, ExecutionStatus.READY.name())
            .append(WorkflowFields.NEXT_ATTEMPT_AT, now)
            .append(WorkflowFields.CREATED_AT, now)
            .append(WorkflowFields.UPDATED_AT, now);
    return collection()
        .insertOne(execution)
        .replaceWithVoid()
        .onFailure(WorkflowExecutionRepository::isDuplicateKey)
        .recoverWithNull();
  }

  /** Returns null when the execution does not exist. */
  public Uni<ExecutionStatus> findStatus(String onboardingId, String commandId) {
    return collection()
        .find(
            byCommand(onboardingId, commandId),
            new FindOptions().projection(Projections.include(WorkflowFields.STATUS)))
        .collect()
        .first()
        .onItem()
        .ifNotNull()
        .transform(document -> ExecutionStatus.valueOf(document.getString(WorkflowFields.STATUS)));
  }

  /** Closes an execution whose result is already on the onboarding. */
  public Uni<Void> closeApplied(String onboardingId, String commandId) {
    return collection()
        .updateOne(
            Filters.and(
                byCommand(onboardingId, commandId),
                Filters.nin(
                    WorkflowFields.STATUS,
                    Stream.of(ExecutionStatus.values())
                        .filter(ExecutionStatus::isClosed)
                        .map(Enum::name)
                        .toList())),
            Updates.combine(
                Updates.set(WorkflowFields.STATUS, ExecutionStatus.SUCCEEDED.name()),
                Updates.set(WorkflowFields.UPDATED_AT, Instant.now())))
        .replaceWithVoid();
  }

  /**
   * Oldest first.
   *
   * @param onboardingId null for the executions of the tenant that have an open incident
   */
  public Uni<List<Document>> find(String onboardingId, int page, int size) {
    return collection()
        .find(
            byOnboarding(onboardingId),
            new FindOptions()
                .sort(Sorts.ascending(WorkflowFields.CREATED_AT))
                .skip(page * size)
                .limit(size))
        .collect()
        .asList();
  }

  public Uni<Long> count(String onboardingId) {
    return collection().countDocuments(byOnboarding(onboardingId));
  }

  /** Returns null when the execution does not exist. */
  public Uni<Document> findByCommand(String onboardingId, String commandId) {
    return collection().find(byCommand(onboardingId, commandId)).collect().first();
  }

  /**
   * Changes an execution while the given incident is still open.
   *
   * @return false when someone else decided in the meantime
   */
  public Uni<Boolean> updateIncident(
      String onboardingId, String commandId, Date openedAt, Bson change) {
    return collection()
        .updateOne(
            Filters.and(
                byCommand(onboardingId, commandId),
                Filters.eq(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name()),
                Filters.eq(ExecutionFields.incident(ExecutionFields.OPENED_AT), openedAt)),
            change)
        .map(result -> result.getMatchedCount() > 0);
  }

  private Bson byOnboarding(String onboardingId) {
    return Filters.and(
        Filters.eq(WorkflowFields.TENANT_ID, tenantContext.requiredTenantId()),
        onboardingId == null
            ? Filters.eq(WorkflowFields.STATUS, ExecutionStatus.NEEDS_REVIEW.name())
            : Filters.eq(WorkflowFields.ONBOARDING_ID, onboardingId));
  }

  private Bson byCommand(String onboardingId, String commandId) {
    String tenantId = tenantContext.requiredTenantId();
    return Filters.and(
        Filters.eq(ID, WorkflowIds.executionId(tenantId, onboardingId, commandId)),
        Filters.eq(WorkflowFields.TENANT_ID, tenantId));
  }

  private static boolean isDuplicateKey(Throwable failure) {
    return failure instanceof MongoWriteException exception
        && exception.getError().getCategory() == ErrorCategory.DUPLICATE_KEY;
  }

  private ReactiveMongoCollection<Document> collection() {
    return mongoClient
        .getDatabase(databaseResolver.resolve())
        .getCollection(WorkflowFields.EXECUTIONS);
  }
}
