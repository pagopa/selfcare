package it.pagopa.selfcare.workflow.execution;

public enum IncidentCause {
  PERMANENT_FAILURE(true),
  RETRIES_EXHAUSTED(true),
  REPEATED_CRASH(true),
  DEADLINE_EXCEEDED(true),
  UNEXPECTED_ERROR(true),
  /** The remote effect may have happened, for example an email. Never repeated automatically. */
  UNCERTAIN_EFFECT(false);

  private final boolean failsOnboarding;

  IncidentCause(boolean failsOnboarding) {
    this.failsOnboarding = failsOnboarding;
  }

  /** Whether the onboarding becomes {@code FAILED}, unless its status is already final. */
  public boolean failsOnboarding() {
    return failsOnboarding;
  }
}
