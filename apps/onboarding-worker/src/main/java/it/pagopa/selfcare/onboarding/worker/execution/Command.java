package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import java.time.Instant;
import java.util.Date;
import org.bson.Document;

/** Pending command of an onboarding. */
public record Command(
    String id,
    String event,
    String state,
    long expectedRevision,
    String recordedStatus,
    String correlationId,
    Instant recordedAt) {

  private static final int SCHEMA_VERSION = 1;

  public static Command first(
      String id, CommandEvent event, String status, String correlationId, Instant now) {
    return new Command(
        id, event.name(), CommandState.READY.name(), 0, status, correlationId, now);
  }

  static Command fromDocument(Document document) {
    Date recordedAt = document.getDate(WorkflowFields.RECORDED_AT);
    return new Command(
        document.getString(WorkflowFields.COMMAND_ID),
        document.getString(WorkflowFields.EVENT),
        document.getString(WorkflowFields.STATE),
        document.get(WorkflowFields.EXPECTED_REVISION) instanceof Number revision
            ? revision.longValue()
            : -1,
        document.getString(WorkflowFields.RECORDED_STATUS),
        document.getString(WorkflowFields.CORRELATION_ID),
        recordedAt == null ? null : recordedAt.toInstant());
  }

  Document toDocument() {
    return new Document(WorkflowFields.SCHEMA_VERSION, SCHEMA_VERSION)
        .append(WorkflowFields.COMMAND_ID, id)
        .append(WorkflowFields.EVENT, event)
        .append(WorkflowFields.STATE, state)
        .append(WorkflowFields.EXPECTED_REVISION, expectedRevision)
        .append(WorkflowFields.RECORDED_STATUS, recordedStatus)
        .append(WorkflowFields.CORRELATION_ID, correlationId)
        .append(WorkflowFields.RECORDED_AT, recordedAt);
  }

  public boolean isReady() {
    return CommandState.READY.name().equals(state);
  }
}
