package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.workflow.definition.WorkflowValue;
import java.time.Instant;
import java.util.Map;

/** Result of an attempt that did not fail. */
public sealed interface StepOutcome {

  static StepOutcome completed() {
    return new Completed(Map.of());
  }

  static StepOutcome completed(WorkflowValue value, String content) {
    return new Completed(Map.of(value, content));
  }

  /**
   * @param outputs values for the next steps. Identifiers only, never personal data
   */
  record Completed(Map<WorkflowValue, String> outputs) implements StepOutcome {}

  /** The step has saved its progress and continues later, on any worker. */
  record Waiting(Instant until) implements StepOutcome {}
}
