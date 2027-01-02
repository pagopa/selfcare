package it.pagopa.selfcare.workflow.plan;

/** An accepted event has no transition. The caller must open an incident. */
public class NoMatchingTransitionException extends RuntimeException {

  public NoMatchingTransitionException(String message) {
    super(message);
  }
}
