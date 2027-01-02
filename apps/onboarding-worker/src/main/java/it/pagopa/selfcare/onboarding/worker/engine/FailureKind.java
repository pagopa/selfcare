package it.pagopa.selfcare.onboarding.worker.engine;

import com.mongodb.MongoException;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import it.pagopa.selfcare.workflow.plan.NoMatchingTransitionException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import java.io.IOException;
import java.util.List;
import org.apache.commons.lang3.exception.ExceptionUtils;

/**
 * Decides whether a failure is worth another attempt.
 *
 * @param cause incident to open when there are no attempts left
 * @param retryable false to stop at the first attempt
 */
public record FailureKind(IncidentCause cause, boolean retryable) {

  private static final List<Class<? extends Throwable>> KNOWN_FAILURES =
      List.of(
          WebApplicationException.class,
          ProcessingException.class,
          IOException.class,
          MongoException.class,
          StepTimeoutException.class,
          IllegalStateException.class,
          GenericOnboardingException.class,
          ResourceNotFoundException.class);

  public static FailureKind of(Throwable failure) {
    if (contains(failure, NonRetryableRestClientException.class)
        || contains(failure, InvalidWorkflowDefinitionException.class)
        || contains(failure, PermanentFailureException.class)) {
      return new FailureKind(IncidentCause.PERMANENT_FAILURE, false);
    }
    if (contains(failure, NoMatchingTransitionException.class)) {
      return new FailureKind(IncidentCause.UNEXPECTED_ERROR, false);
    }
    boolean known = KNOWN_FAILURES.stream().anyMatch(type -> contains(failure, type));
    return new FailureKind(
        known ? IncidentCause.RETRIES_EXHAUSTED : IncidentCause.UNEXPECTED_ERROR, true);
  }

  /**
   * Description that can be stored and logged: class names and HTTP status only. The messages can
   * contain response bodies and personal data.
   */
  public static String describe(Throwable failure) {
    StringBuilder description = new StringBuilder(failure.getClass().getSimpleName());
    Throwable root = ExceptionUtils.getRootCause(failure);
    if (root != null && root != failure) {
      description.append(" caused by ").append(root.getClass().getSimpleName());
    }
    int index = ExceptionUtils.indexOfType(failure, WebApplicationException.class);
    if (index >= 0
        && ExceptionUtils.getThrowableList(failure).get(index)
            instanceof WebApplicationException exception
        && exception.getResponse() != null) {
      description.append(" (HTTP ").append(exception.getResponse().getStatus()).append(')');
    }
    return description.toString();
  }

  private static boolean contains(Throwable failure, Class<? extends Throwable> type) {
    return ExceptionUtils.indexOfType(failure, type) >= 0;
  }
}
