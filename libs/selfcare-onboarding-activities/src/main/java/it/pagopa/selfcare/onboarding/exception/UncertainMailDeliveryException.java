package it.pagopa.selfcare.onboarding.exception;

/**
 * The mail server may have accepted the message even though the call failed, for example when the
 * reply is lost: sending it again could deliver it twice.
 */
public class UncertainMailDeliveryException extends GenericOnboardingException {

  public UncertainMailDeliveryException(String message, Throwable cause) {
    super(message, cause);
  }
}
