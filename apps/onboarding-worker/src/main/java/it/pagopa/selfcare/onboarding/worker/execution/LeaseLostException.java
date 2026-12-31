package it.pagopa.selfcare.onboarding.worker.execution;

/** The execution is not leased by this run any more: stop without writing anything else. */
public class LeaseLostException extends RuntimeException {

  public LeaseLostException(String executionId) {
    super("Lease lost on execution " + executionId);
  }
}
