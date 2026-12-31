package it.pagopa.selfcare.onboarding.service;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionsResponse;

/** Executions of the worker, and what an operator can decide when one of them cannot continue. */
public interface WorkflowExecutionService {

  /**
   * @param onboardingId null for the executions of the tenant that have an open incident
   */
  Uni<WorkflowExecutionsResponse> findExecutions(String onboardingId, int page, int size);

  /**
   * Starts again from the step that failed. When the incident is about an email with an unknown
   * outcome, the operator states that it was not delivered: it is sent again.
   */
  Uni<Void> resume(String onboardingId, String commandId, OperatorDecision decision);

  /** Records an email with an unknown outcome as delivered and continues after it. */
  Uni<Void> confirmEffect(String onboardingId, String commandId, OperatorDecision decision);

  /** Gives up: the onboarding becomes {@code FAILED}, unless it has already ended otherwise. */
  Uni<Void> close(String onboardingId, String commandId, OperatorDecision decision);

  record OperatorDecision(String operatorId, String reason) {}
}
