package it.pagopa.selfcare.workflow.execution;

public enum ExecutionStatus {
  READY,
  /** Leased by a worker. Claimable again when the lease expires. */
  RUNNING,
  RETRY_WAIT,
  WAITING_CHILDREN,
  /** Every step is done; only the domain write or its confirmation is left. */
  COMMITTING,
  SUCCEEDED,
  /** Closed without a domain write, because the onboarding no longer expects this command. */
  SUPERSEDED,
  /** Stopped by an incident until an operator acts. */
  NEEDS_REVIEW;

  public boolean isClosed() {
    return this == SUCCEEDED || this == SUPERSEDED;
  }
}
