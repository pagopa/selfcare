package it.pagopa.selfcare.onboarding.worker.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mongodb.MongoTimeoutException;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;
import java.net.ConnectException;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class FailureKindTest {

  private static final String PERSONAL_DATA = "RSSMRA80A01H501U";

  static Stream<Arguments> failures() {
    return Stream.of(
        Arguments.of(
            new GenericOnboardingException(
                PERSONAL_DATA,
                new NonRetryableRestClientException(
                    PERSONAL_DATA, Response.status(400).build())),
            IncidentCause.PERMANENT_FAILURE,
            false,
            "GenericOnboardingException caused by NonRetryableRestClientException (HTTP 400)"),
        Arguments.of(
            new InternalServerErrorException(PERSONAL_DATA),
            IncidentCause.RETRIES_EXHAUSTED,
            true,
            "InternalServerErrorException (HTTP 500)"),
        Arguments.of(
            new ProcessingException(PERSONAL_DATA, new ConnectException(PERSONAL_DATA)),
            IncidentCause.RETRIES_EXHAUSTED,
            true,
            "ProcessingException caused by ConnectException"),
        Arguments.of(
            new MongoTimeoutException(PERSONAL_DATA),
            IncidentCause.RETRIES_EXHAUSTED,
            true,
            "MongoTimeoutException"),
        Arguments.of(
            new NullPointerException(PERSONAL_DATA),
            IncidentCause.UNEXPECTED_ERROR,
            true,
            "NullPointerException"));
  }

  @ParameterizedTest
  @MethodSource("failures")
  void of_decidesTheRetryAndTheDescriptionHasNoPersonalData(
      RuntimeException failure, IncidentCause cause, boolean retryable, String description) {
    assertEquals(new FailureKind(cause, retryable), FailureKind.of(failure));
    assertEquals(description, FailureKind.describe(failure));
  }
}
