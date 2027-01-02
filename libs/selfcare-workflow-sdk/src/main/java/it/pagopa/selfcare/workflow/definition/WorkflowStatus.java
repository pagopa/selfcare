package it.pagopa.selfcare.workflow.definition;

/** Onboarding statuses that a definition can use. Technical and closing statuses are excluded. */
public enum WorkflowStatus {
  REQUEST,
  TOBEVALIDATED,
  PENDING,
  PENDING_IN_REVIEW,
  COMPLETED
}
