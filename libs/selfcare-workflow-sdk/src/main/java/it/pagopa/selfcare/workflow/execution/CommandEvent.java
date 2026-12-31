package it.pagopa.selfcare.workflow.execution;

import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import java.util.Optional;

/** Events of a command. All but the rejection can be used in a definition. */
public enum CommandEvent {
  REQUEST_SUBMITTED("request", WorkflowEvent.REQUEST_SUBMITTED),
  PROCESSING_REQUESTED("processing", WorkflowEvent.PROCESSING_REQUESTED),
  APPROVAL_RECORDED("approval", WorkflowEvent.APPROVAL_RECORDED),
  SIGNATURE_RECORDED("signature", WorkflowEvent.SIGNATURE_RECORDED),
  /** The onboarding is already {@code REJECTED}: only the email is left to send. */
  REJECTION_RECORDED("rejection", null);

  private final String label;
  private final WorkflowEvent definitionEvent;

  CommandEvent(String label, WorkflowEvent definitionEvent) {
    this.label = label;
    this.definitionEvent = definitionEvent;
  }

  String label() {
    return label;
  }

  public Optional<WorkflowEvent> definitionEvent() {
    return Optional.ofNullable(definitionEvent);
  }
}
