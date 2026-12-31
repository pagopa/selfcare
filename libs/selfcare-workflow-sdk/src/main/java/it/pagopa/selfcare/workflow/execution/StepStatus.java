package it.pagopa.selfcare.workflow.execution;

public enum StepStatus {
  PENDING,
  SUCCEEDED,
  /** Its condition was false. */
  SKIPPED,
  /** Failed for good. The transition goes on only if the step is optional. */
  FAILED
}
