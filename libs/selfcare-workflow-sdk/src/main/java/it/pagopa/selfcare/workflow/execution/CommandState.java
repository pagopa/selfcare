package it.pagopa.selfcare.workflow.execution;

public enum CommandState {
  /** Recorded before an upload to another service. Not executable yet. */
  PREPARING,
  READY
}
