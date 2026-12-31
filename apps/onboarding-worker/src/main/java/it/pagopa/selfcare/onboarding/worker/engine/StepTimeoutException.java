package it.pagopa.selfcare.onboarding.worker.engine;

/** The attempt did not end in time. Its remote effects may still happen. */
public class StepTimeoutException extends RuntimeException {

  public StepTimeoutException(String message) {
    super(message);
  }
}
