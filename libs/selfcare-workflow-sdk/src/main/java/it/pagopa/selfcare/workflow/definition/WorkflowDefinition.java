package it.pagopa.selfcare.workflow.definition;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Immutable description of one version of a workflow. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkflowDefinition(
    @JsonProperty("schemaVersion") Integer schemaVersion,
    @JsonProperty("tenantId") String tenantId,
    @JsonProperty("definitionId") String definitionId,
    @JsonProperty("definitionVersion") Integer definitionVersion,
    @JsonProperty("workflowType") WorkflowFamily workflowType,
    @JsonProperty("entryStates") List<WorkflowStatus> entryStates,
    @JsonProperty("transitions") List<WorkflowTransition> transitions) {

  public static final int CURRENT_SCHEMA_VERSION = 1;

  public WorkflowDefinition {
    entryStates = entryStates == null ? null : List.copyOf(entryStates);
    transitions = transitions == null ? null : List.copyOf(transitions);
  }

  /** Document ID in {@code selcProduct.workflowDefinitions}. */
  @JsonIgnore
  public String documentId() {
    return documentId(tenantId, definitionId, definitionVersion);
  }

  public static String documentId(String tenantId, String definitionId, int definitionVersion) {
    return tenantId + ":" + definitionId + ":" + definitionVersion;
  }
}
