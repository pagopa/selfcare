package it.pagopa.selfcare.product.service;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionPublishedResponse;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;

/** Published workflow definitions of the tenant in the current context. */
public interface WorkflowDefinitionService {

  Uni<WorkflowDefinitionPublishedResponse> publish(String json, String actor);

  /** Exact version, or a not found failure. */
  Uni<WorkflowDefinition> getVersion(String definitionId, int definitionVersion);
}
