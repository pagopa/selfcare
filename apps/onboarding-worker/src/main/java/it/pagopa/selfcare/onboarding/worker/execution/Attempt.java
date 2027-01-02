package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import java.time.Instant;
import org.bson.Document;

/**
 * Entry of the technical history. It never carries messages, payloads or personal data.
 *
 * @param step step code, or the name of the internal phase
 * @param number starts from 1
 * @param error class and HTTP status of the failure, null when the attempt succeeded
 */
public record Attempt(
    String step,
    int number,
    Instant startedAt,
    Instant endedAt,
    Outcome outcome,
    String error,
    String workerRevision) {

  public enum Outcome {
    SUCCEEDED,
    FAILED
  }

  Document toDocument() {
    Document document =
        new Document(ExecutionFields.STEP, step)
            .append(ExecutionFields.ATTEMPT, number)
            .append(ExecutionFields.STARTED_AT, startedAt)
            .append(ExecutionFields.ENDED_AT, endedAt)
            .append(ExecutionFields.OUTCOME, outcome.name());
    if (error != null) {
      document.append(ExecutionFields.ERROR, error);
    }
    return document.append(ExecutionFields.WORKER_REVISION, workerRevision);
  }
}
