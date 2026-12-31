package it.pagopa.selfcare.workflow.execution;

/** Fields shared by onboarding-ms, the worker and the Function App on {@code selcOnboarding}. */
public final class WorkflowFields {

  public static final String ONBOARDINGS = "onboardings";
  public static final String EXECUTIONS = "workflowExecutions";

  /** Fields of {@code onboardings}. Change them with field-level updates only. */
  public static final String TENANT_ID = "tenantId";

  public static final String ENGINE = "engine";
  public static final String PLAN_SOURCE = "planSource";
  public static final String DEFINITION_ID = "definitionId";
  public static final String DEFINITION_VERSION = "definitionVersion";
  public static final String REVISION = "revision";
  public static final String PENDING_COMMAND = "pendingCommand";
  public static final String LAST_APPLIED_COMMAND_ID = "lastAppliedCommandId";

  /** Fields of {@code pendingCommand}. */
  public static final String SCHEMA_VERSION = "schemaVersion";

  public static final String COMMAND_ID = "commandId";
  public static final String EVENT = "event";
  public static final String STATE = "state";
  public static final String EXPECTED_REVISION = "expectedRevision";
  public static final String RECORDED_STATUS = "recordedStatus";
  public static final String CORRELATION_ID = "correlationId";
  public static final String RECORDED_AT = "recordedAt";

  /** Fields of {@code workflowExecutions} written when the execution is enqueued. */
  public static final String ONBOARDING_ID = "onboardingId";

  public static final String STATUS = "status";
  public static final String NEXT_ATTEMPT_AT = "nextAttemptAt";
  public static final String CREATED_AT = "createdAt";
  public static final String UPDATED_AT = "updatedAt";

  private WorkflowFields() {}

  public static String pendingCommand(String field) {
    return PENDING_COMMAND + "." + field;
  }
}
