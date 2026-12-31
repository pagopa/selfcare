package it.pagopa.selfcare.workflow.execution;

/** Engine that owns the transitions of one onboarding for its whole life. */
public enum WorkflowEngine {
  /** Durable Functions. Also the owner of every onboarding without a marker. */
  DURABLE,
  WORKER;

  /**
   * @throws IllegalArgumentException for an unknown marker: stop instead of trying another engine
   */
  public static WorkflowEngine fromMarker(String marker) {
    return marker == null ? DURABLE : valueOf(marker);
  }
}
