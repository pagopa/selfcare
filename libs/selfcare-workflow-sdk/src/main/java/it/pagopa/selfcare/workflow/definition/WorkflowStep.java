package it.pagopa.selfcare.workflow.definition;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One step of a transition. It is always an object in JSON, even without options. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkflowStep(
    @JsonProperty("step") StepCode step,
    @JsonProperty("when") StepCondition when,
    @JsonProperty("onFailure") OnFailure onFailure) {

  public static WorkflowStep of(StepCode step) {
    return new WorkflowStep(step, null, null);
  }

  public static WorkflowStep when(StepCondition condition, StepCode step) {
    return new WorkflowStep(step, condition, null);
  }

  public static WorkflowStep optional(StepCode step) {
    return new WorkflowStep(step, null, OnFailure.CONTINUE);
  }

  public boolean continuesOnFailure() {
    return onFailure == OnFailure.CONTINUE;
  }
}
