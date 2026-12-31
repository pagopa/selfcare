package it.pagopa.selfcare.onboarding.worker.engine;

/** Failure that another attempt cannot fix, for example invalid data. */
public class PermanentFailureException extends RuntimeException {

  public PermanentFailureException(String message) {
    super(message);
  }
}
