package it.pagopa.selfcare.onboarding.worker.execution;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.FindIterable;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import it.pagopa.selfcare.onboarding.context.TenantDataIsolation;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.bson.BsonDocument;
import org.bson.BsonDocumentReader;
import org.bson.BsonDocumentWriter;
import org.bson.Document;
import org.bson.codecs.DecoderContext;
import org.bson.codecs.EncoderContext;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.conversions.Bson;

/** Conditional writes on the onboardings. The rest of the document is never written back. */
@ApplicationScoped
@RequiredArgsConstructor
public class OnboardingStore {

  private static final String FAILED = "FAILED";

  private static final Bson RELEVANT_FIELDS =
      Projections.include(
          WorkflowFields.STATUS,
          WorkflowFields.ENGINE,
          WorkflowFields.REVISION,
          WorkflowFields.PLAN_SOURCE,
          WorkflowFields.DEFINITION_ID,
          WorkflowFields.DEFINITION_VERSION,
          WorkflowFields.PENDING_COMMAND,
          WorkflowFields.LAST_APPLIED_COMMAND_ID,
          "productId",
          "workflowType",
          "activatedAt");

  private final TenantCollections collections;
  private final TenantDataIsolation dataIsolation;

  public Optional<OnboardingRecord> find(String onboardingId) {
    return Optional.ofNullable(
            collections.onboardings().find(byId(onboardingId)).projection(RELEVANT_FIELDS).first())
        .map(OnboardingRecord::new);
  }

  /**
   * Applies the result of a command, once.
   *
   * @return false when the onboarding changed in the meantime: nothing is written
   */
  public boolean commit(String onboardingId, Command command, String status) {
    return update(
        stillPending(onboardingId, command),
        Updates.combine(
            Updates.set(WorkflowFields.STATUS, status),
            Updates.set(WorkflowFields.UPDATED_AT, LocalDateTime.now()),
            Updates.set(WorkflowFields.LAST_APPLIED_COMMAND_ID, command.id()),
            Updates.inc(WorkflowFields.REVISION, 1L),
            Updates.unset(WorkflowFields.PENDING_COMMAND)));
  }

  /** The command and the revision do not change, so that an operator can resume the execution. */
  public boolean fail(String onboardingId, Command command) {
    return update(
        stillPending(onboardingId, command),
        Updates.combine(
            Updates.set(WorkflowFields.STATUS, FAILED),
            Updates.set(WorkflowFields.UPDATED_AT, LocalDateTime.now())));
  }

  /**
   * Adds an onboarding already assigned to the worker, together with its first command.
   *
   * @return false when it is already there: the stored one is left as it is
   */
  public boolean insertAssigned(Onboarding onboarding, PinnedPlan plan, Command command) {
    Document document =
        encode(onboarding)
            .append(WorkflowFields.ENGINE, WorkflowEngine.WORKER.name())
            .append(WorkflowFields.REVISION, command.expectedRevision())
            .append(WorkflowFields.PLAN_SOURCE, plan.source())
            .append(WorkflowFields.DEFINITION_ID, plan.definitionId())
            .append(WorkflowFields.DEFINITION_VERSION, plan.definitionVersion())
            .append(WorkflowFields.PENDING_COMMAND, command.toDocument());
    try {
      collections.onboardings().insertOne(document);
      return true;
    } catch (MongoWriteException exception) {
      if (exception.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) {
        return false;
      }
      throw exception;
    }
  }

  /**
   * Both ends included. The results are read from one cursor: with separate pages, a command
   * applied in the meantime would move the others and hide some of them.
   */
  public void forEachReadyCommand(
      Instant from, Instant to, int pageSize, Consumer<List<OnboardingRecord>> action) {
    List<OnboardingRecord> page = new ArrayList<>();
    withCommand(
            Filters.and(
                Filters.eq(state(), CommandState.READY.name()),
                Filters.gte(recordedAt(), from),
                Filters.lte(recordedAt(), to)))
        .batchSize(pageSize)
        .forEach(
            document -> {
              page.add(new OnboardingRecord(document));
              if (page.size() == pageSize) {
                action.accept(List.copyOf(page));
                page.clear();
              }
            });
    if (!page.isEmpty()) {
      action.accept(page);
    }
  }

  /** Reservations never confirmed. A failed onboarding already waits for an operator. */
  public List<OnboardingRecord> withPreparingCommand(Instant to, int limit) {
    return withCommand(
            Filters.and(
                Filters.eq(state(), CommandState.PREPARING.name()),
                Filters.lte(recordedAt(), to),
                Filters.ne(WorkflowFields.STATUS, FAILED)))
        .sort(Sorts.ascending(recordedAt()))
        .limit(limit)
        .map(OnboardingRecord::new)
        .into(new ArrayList<>());
  }

  /** The new time keeps the command inside the next scans, until its execution is added. */
  public boolean markReady(String onboardingId, Command command, Instant now) {
    return updatePreparing(
        onboardingId,
        command,
        Updates.combine(
            Updates.set(state(), CommandState.READY.name()), Updates.set(recordedAt(), now)));
  }

  public boolean discardPreparing(String onboardingId, Command command) {
    return updatePreparing(
        onboardingId, command, Updates.unset(WorkflowFields.PENDING_COMMAND));
  }

  private boolean updatePreparing(String onboardingId, Command command, Bson change) {
    return update(
        Filters.and(
            stillPending(onboardingId, command),
            Filters.eq(state(), CommandState.PREPARING.name())),
        change);
  }

  private boolean update(Bson filter, Bson change) {
    return collections.onboardings().updateOne(filter, change).getMatchedCount() > 0;
  }

  private FindIterable<Document> withCommand(Bson filter) {
    return collections
        .onboardings()
        .find(Filters.and(dataIsolation.tenantFilter(), worker(), filter))
        .projection(RELEVANT_FIELDS);
  }

  private Document encode(Onboarding onboarding) {
    CodecRegistry registry = collections.codecRegistry();
    BsonDocument encoded = new BsonDocument();
    registry
        .get(Onboarding.class)
        .encode(new BsonDocumentWriter(encoded), onboarding, EncoderContext.builder().build());
    return registry
        .get(Document.class)
        .decode(new BsonDocumentReader(encoded), DecoderContext.builder().build());
  }

  /**
   * The time is part of the condition because it changes when a reservation is renewed and when an
   * operator resumes the command: a write decided before that must not win.
   */
  private Bson stillPending(String onboardingId, Command command) {
    return Filters.and(
        byId(onboardingId),
        worker(),
        Filters.eq(WorkflowFields.REVISION, command.expectedRevision()),
        Filters.eq(WorkflowFields.pendingCommand(WorkflowFields.COMMAND_ID), command.id()),
        Filters.eq(recordedAt(), command.recordedAt()),
        Filters.eq(WorkflowFields.STATUS, command.recordedStatus()));
  }

  private Bson byId(String onboardingId) {
    return Filters.and(
        dataIsolation.tenantFilter(), Filters.eq(ExecutionFields.ID, onboardingId));
  }

  private static Bson worker() {
    return Filters.eq(WorkflowFields.ENGINE, WorkflowEngine.WORKER.name());
  }

  private static String state() {
    return WorkflowFields.pendingCommand(WorkflowFields.STATE);
  }

  private static String recordedAt() {
    return WorkflowFields.pendingCommand(WorkflowFields.RECORDED_AT);
  }
}
