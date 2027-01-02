package it.pagopa.selfcare.workflow.definition;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkflowTransition(
    @JsonProperty("from") WorkflowStatus from,
    @JsonProperty("on") WorkflowEvent on,
    @JsonProperty("when") SigningOutcome when,
    @JsonProperty("steps") List<WorkflowStep> steps,
    @JsonProperty("to") WorkflowStatus to) {

  public WorkflowTransition {
    steps = steps == null ? null : List.copyOf(steps);
  }
}
