package it.pagopa.selfcare.workflow.definition;

import java.util.Set;

/** Events that a definition can react to, with the statuses in which each one can be recorded. */
public enum WorkflowEvent {
  /** The onboarding is in {@code REQUEST} and its mandatory documents are present. */
  REQUEST_SUBMITTED(Set.of(WorkflowStatus.REQUEST)),
  /** Only the first command of an onboarding created directly in {@code PENDING}. */
  PROCESSING_REQUESTED(Set.of(WorkflowStatus.PENDING)),
  /** An authorized approver recorded a positive decision. */
  APPROVAL_RECORDED(Set.of(WorkflowStatus.TOBEVALIDATED)),
  /** The signed contract was accepted and stored. */
  SIGNATURE_RECORDED(Set.of(WorkflowStatus.PENDING, WorkflowStatus.PENDING_IN_REVIEW));

  private final Set<WorkflowStatus> allowedFrom;

  WorkflowEvent(Set<WorkflowStatus> allowedFrom) {
    this.allowedFrom = allowedFrom;
  }

  public boolean isAllowedFrom(WorkflowStatus status) {
    return allowedFrom.contains(status);
  }
}
