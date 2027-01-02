package it.pagopa.selfcare.workflow.execution;

/**
 * Fields added to {@code workflowExecutions} after the enqueue. The worker writes them; onboarding-ms
 * reads them and changes them only for a decision of an operator on an open incident.
 */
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

  /** Statuses of the onboarding before and after the transition. */
  public static final String FROM = "from";

  public static final String TO = "to";

  /** Signing decision in the transition, result in an attempt. */
  public static final String OUTCOME = "outcome";

  public static final String STEP = "step";
  public static final String OUTPUTS = "outputs";
  public static final String PROGRESS = "progress";
  public static final String ERROR = "error";

  /** Recipient whose delivery started and whose outcome is not recorded yet. */
  public static final String SENDING = "sending";

  /** Recipients already served. */
  public static final String SENT = "sent";
  /** Recipients whose email was refused by user-ms: it is not sent again. */
  public static final String NOT_SENT = "notSent";

  public static final String ATTEMPT = "attempt";
  public static final String ENDED_AT = "endedAt";
  public static final String WORKER_REVISION = "workerRevision";

  public static final String CAUSE = "cause";
  public static final String OPENED_AT = "openedAt";
  /**
   * {@code recordedAt} of the command when the incident was opened. Resuming changes the one on the
   * onboarding: a failure or a decision that still refers to the old one comes too late.
   */
  public static final String COMMAND_RECORDED_AT = "commandRecordedAt";

  /** Present until the incident has been reported on the onboarding as {@code FAILED}. */
  public static final String FAILURE_PENDING = "failurePending";

  /** Decisions taken by the operators on the incidents of this execution. */
  public static final String OPERATOR_ACTIONS = "operatorActions";

  public static final String ACTION = "action";
  public static final String OPERATOR_ID = "operatorId";
  public static final String REASON = "reason";
  public static final String PERFORMED_AT = "performedAt";

  private ExecutionFields() {}

  public static String step(Enum<?> code, String field) {
    return step(code.name(), field);
  }

  public static String step(String code, String field) {
    return STEPS + "." + code + "." + field;
  }

  public static String incident(String field) {
    return INCIDENT + "." + field;
  }
}
