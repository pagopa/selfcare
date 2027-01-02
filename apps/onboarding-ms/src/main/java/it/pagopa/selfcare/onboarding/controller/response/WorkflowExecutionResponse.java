package it.pagopa.selfcare.onboarding.controller.response;

import java.time.Instant;
import java.util.List;
import lombok.Data;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/** Technical state of a workflow command. It never contains outputs or personal data. */
@Data
public class WorkflowExecutionResponse {

  private String onboardingId;
  private String commandId;
  private String event;

  @Schema(
      description =
          "READY, RUNNING, RETRY_WAIT, WAITING_CHILDREN, COMMITTING, SUCCEEDED, SUPERSEDED or "
              + "NEEDS_REVIEW")
  private String status;

  private String correlationId;
  private Instant createdAt;
  private Instant updatedAt;
  private Instant nextAttemptAt;
  private Instant closedAt;
  private String closeReason;

  private String planSource;
  private String definitionId;
  private Integer definitionVersion;

  @Schema(description = "Status of the onboarding when the command was accepted")
  private String fromStatus;

  @Schema(description = "Status that the onboarding reaches when every step is completed")
  private String toStatus;

  private List<Step> steps;
  private Incident incident;
  private List<Attempt> attempts;
  private List<OperatorAction> operatorActions;

  @Data
  @Schema(name = "WorkflowExecutionStep")
  public static class Step {
    private String step;

    @Schema(description = "PENDING, SUCCEEDED, SKIPPED or FAILED")
    private String status;
  }

  @Data
  @Schema(name = "WorkflowExecutionIncident")
  public static class Incident {
    private String cause;
    private String step;
    private Integer attempts;
    private Instant openedAt;
    private String error;

    @Schema(
        description =
            "Recipient whose email has an unknown outcome: user ID and role, or \"onboarding\" for "
                + "the emails sent once")
    private String uncertainRecipient;
  }

  @Data
  @Schema(name = "WorkflowExecutionAttempt")
  public static class Attempt {
    private String step;
    private Integer attempt;
    private Instant startedAt;
    private Instant endedAt;
    private String outcome;
    private String error;
    private String workerRevision;
  }

  @Data
  @Schema(name = "WorkflowExecutionOperatorAction")
  public static class OperatorAction {
    private String action;
    private String operatorId;
    private String reason;
    private Instant performedAt;

    @Schema(description = "Incident on which the operator decided")
    private Incident incident;
  }
}
