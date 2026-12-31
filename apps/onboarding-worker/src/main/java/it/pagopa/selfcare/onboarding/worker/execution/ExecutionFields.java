package it.pagopa.selfcare.onboarding.worker.execution;

/** Fields of an execution written only by the worker. The others are in {@code WorkflowFields}. */
public final class ExecutionFields {

  public static final String ID = "_id";

  public static final String LEASE_OWNER = "leaseOwner";
  public static final String LEASE_GENERATION = "leaseGeneration";
  public static final String LEASE_EXPIRIES = "leaseExpiries";

  /** Failed attempts of the current step. */
  public static final String ATTEMPTS = "attempts";

  /** First time the onboarding did not match the command. Removed when it matches again. */
  public static final String MISMATCH_SINCE = "mismatchSince";

  public static final String STARTED_AT = "startedAt";
  public static final String ACTIVATED_AT_PRESENT = "activatedAtPresent";
  public static final String TRANSITION = "transition";
  public static final String STEPS = "steps";
  public static final String HISTORY = "history";
  public static final String INCIDENT = "incident";
  public static final String CLOSED_AT = "closedAt";
  public static final String CLOSE_REASON = "closeReason";

  public static final String STEP = "step";
  public static final String OUTPUTS = "outputs";
  public static final String PROGRESS = "progress";
  public static final String ERROR = "error";

  /** Recipient whose delivery started and whose outcome is not recorded yet. */
  public static final String SENDING = "sending";

  /** Recipients already served. */
  public static final String SENT = "sent";

  public static final String CAUSE = "cause";
  public static final String OPENED_AT = "openedAt";

  /** Present until the incident has been reported on the onboarding as {@code FAILED}. */
  public static final String FAILURE_PENDING = "failurePending";

  private ExecutionFields() {}

  public static String step(Enum<?> code, String field) {
    return STEPS + "." + code.name() + "." + field;
  }

  public static String incident(String field) {
    return INCIDENT + "." + field;
  }
}
