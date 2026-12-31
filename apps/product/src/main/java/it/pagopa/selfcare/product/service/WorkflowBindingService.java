package it.pagopa.selfcare.product.service;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.model.dto.request.WorkflowBindingRequest;
import it.pagopa.selfcare.product.model.dto.response.WorkflowBindingResponse;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;

/** Definitions selected for new onboardings, for the tenant in the current context. */
public interface WorkflowBindingService {

  /** Active definition, or null when new onboardings use the current Java plan. */
  Uni<WorkflowBindingResponse> findActive(String productId, WorkflowFamily workflowType);

  /** Activation and rollback are the same operation with a different version. */
  Uni<WorkflowBindingResponse> bind(
      String productId, WorkflowFamily workflowType, WorkflowBindingRequest request, String actor);

  /** Returns new onboardings to the current Java plan. */
  Uni<Void> unbind(String productId, WorkflowFamily workflowType, String reason, String actor);
}
