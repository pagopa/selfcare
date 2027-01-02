package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.exception.UncertainMailDeliveryException;
import it.pagopa.selfcare.onboarding.service.OnboardingRepositoryService;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowValue;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;

/** What one attempt of a step can use: the onboarding, earlier outputs and its own progress. */
public class StepContext {

  private final ExecutionStore executions;
  private final OnboardingRepositoryService onboardings;
  private final Execution execution;
  private final StepCode code;

  private Document progress;
  private boolean cancelled;

  public StepContext(
      ExecutionStore executions,
      OnboardingRepositoryService onboardings,
      Execution execution,
      StepCode code) {
    this.executions = executions;
    this.onboardings = onboardings;
    this.execution = execution;
    this.code = code;
    this.progress = execution.progress(code);
  }

  public Execution execution() {
    return execution;
  }

  public StepCode code() {
    return code;
  }

  public String onboardingId() {
    return execution.onboardingId();
  }

  /**
   * Reads the onboarding again on every call, because some activities change the object they
   * receive. The institution created by an earlier step is taken from its output when the read does
   * not show it yet.
   */
  public Onboarding loadOnboarding() {
    Onboarding onboarding =
        onboardings
            .findById(execution.onboardingId())
            .orElseThrow(
                () ->
                    new ResourceNotFoundException(
                        "Onboarding " + execution.onboardingId() + " not found"));
    Institution institution = onboarding.getInstitution();
    if (institution != null && StringUtils.isBlank(institution.getId())) {
      execution.output(WorkflowValue.INSTITUTION_ID).ifPresent(institution::setId);
    }
    return onboarding;
  }

  public synchronized Document progress() {
    return new Document(progress);
  }

  /** Nothing is saved after the attempt has been abandoned, so a late result is discarded. */
  public synchronized void updateProgress(UnaryOperator<Document> change) {
    if (cancelled) {
      throw new IllegalStateException("The attempt is over");
    }
    Document updated = change.apply(new Document(progress));
    executions.saveProgress(execution, code, updated, Instant.now());
    progress = updated;
  }

  /**
   * Delivers a message to a recipient at most once. The intention is saved before and the result
   * after, so an interruption in between is visible and never becomes a second message.
   *
   * @param recipient stable key without personal data
   */
  public void deliverOnce(String recipient, Runnable delivery) {
    requestOnce(
        recipient,
        () -> {
          delivery.run();
          return true;
        });
  }

  /**
   * Same as {@link #deliverOnce} for a message that can be refused without stopping the step.
   *
   * @param request returns false when the message is refused: this is saved and it is not sent again
   * @return false when the message has just been refused
   */
  public boolean requestOnce(String recipient, BooleanSupplier request) {
    Document current = progress();
    if (recipients(current, ExecutionFields.SENT).contains(recipient)
        || recipients(current, ExecutionFields.NOT_SENT).contains(recipient)) {
      return true;
    }
    updateProgress(saved -> saved.append(ExecutionFields.SENDING, recipient));
    boolean accepted;
    try {
      accepted = request.getAsBoolean();
    } catch (UncertainMailDeliveryException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      updateProgress(StepContext::withoutSending);
      throw exception;
    }
    String outcome = accepted ? ExecutionFields.SENT : ExecutionFields.NOT_SENT;
    updateProgress(
        saved -> {
          List<String> recipients = new ArrayList<>(recipients(saved, outcome));
          recipients.add(recipient);
          return withoutSending(saved).append(outcome, recipients);
        });
    return accepted;
  }

  /**
   * Ends the attempt.
   *
   * @return true when a delivery started and its outcome is not known
   */
  public synchronized boolean cancel() {
    cancelled = true;
    return progress.get(ExecutionFields.SENDING) != null;
  }

  private static Document withoutSending(Document progress) {
    progress.remove(ExecutionFields.SENDING);
    return progress;
  }

  private static List<String> recipients(Document progress, String outcome) {
    return progress.getList(outcome, String.class, List.of());
  }
}
