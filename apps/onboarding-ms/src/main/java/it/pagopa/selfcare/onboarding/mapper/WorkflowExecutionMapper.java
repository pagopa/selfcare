package it.pagopa.selfcare.onboarding.mapper;

import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse.Attempt;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse.Incident;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse.OperatorAction;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse.Step;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.StepStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;

/** Shows an execution without the outputs of its steps and without its lease. */
public final class WorkflowExecutionMapper {

  private WorkflowExecutionMapper() {}

  public static WorkflowExecutionResponse toResponse(Document execution) {
    WorkflowExecutionResponse response = new WorkflowExecutionResponse();
    response.setOnboardingId(execution.getString(WorkflowFields.ONBOARDING_ID));
    response.setCommandId(execution.getString(WorkflowFields.COMMAND_ID));
    response.setEvent(execution.getString(WorkflowFields.EVENT));
    response.setStatus(execution.getString(WorkflowFields.STATUS));
    response.setCorrelationId(execution.getString(WorkflowFields.CORRELATION_ID));
    response.setCreatedAt(instant(execution, WorkflowFields.CREATED_AT));
    response.setUpdatedAt(instant(execution, WorkflowFields.UPDATED_AT));
    response.setNextAttemptAt(instant(execution, WorkflowFields.NEXT_ATTEMPT_AT));
    response.setClosedAt(instant(execution, ExecutionFields.CLOSED_AT));
    response.setCloseReason(execution.getString(ExecutionFields.CLOSE_REASON));
    response.setPlanSource(execution.getString(WorkflowFields.PLAN_SOURCE));
    response.setDefinitionId(execution.getString(WorkflowFields.DEFINITION_ID));
    response.setDefinitionVersion(execution.getInteger(WorkflowFields.DEFINITION_VERSION));
    Document transition = document(execution, ExecutionFields.TRANSITION);
    response.setFromStatus(transition.getString(ExecutionFields.FROM));
    response.setToStatus(transition.getString(ExecutionFields.TO));
    response.setSteps(
        documents(transition, ExecutionFields.STEPS).stream()
            .map(step -> step(execution, step))
            .toList());
    response.setIncident(incident(execution, uncertainRecipient(execution)));
    response.setAttempts(
        documents(execution, ExecutionFields.HISTORY).stream()
            .map(WorkflowExecutionMapper::attempt)
            .toList());
    response.setOperatorActions(
        documents(execution, ExecutionFields.OPERATOR_ACTIONS).stream()
            .map(WorkflowExecutionMapper::operatorAction)
            .toList());
    return response;
  }

  /** Recipient whose email was being sent when the open incident stopped the execution. */
  public static String uncertainRecipient(Document execution) {
    String failedStep = document(execution, ExecutionFields.INCIDENT).getString(ExecutionFields.STEP);
    return failedStep == null
        ? null
        : document(
                document(document(execution, ExecutionFields.STEPS), failedStep),
                ExecutionFields.PROGRESS)
            .getString(ExecutionFields.SENDING);
  }

  private static Step step(Document execution, Document planned) {
    String code = planned.getString(ExecutionFields.STEP);
    Step step = new Step();
    step.setStep(code);
    step.setStatus(
        Optional.ofNullable(
                document(document(execution, ExecutionFields.STEPS), code)
                    .getString(WorkflowFields.STATUS))
            .orElse(StepStatus.PENDING.name()));
    return step;
  }

  private static Incident incident(Document parent, String uncertainRecipient) {
    Document source = parent.get(ExecutionFields.INCIDENT, Document.class);
    if (source == null) {
      return null;
    }
    Incident incident = new Incident();
    incident.setCause(source.getString(ExecutionFields.CAUSE));
    incident.setStep(source.getString(ExecutionFields.STEP));
    incident.setAttempts(source.getInteger(ExecutionFields.ATTEMPTS));
    incident.setOpenedAt(instant(source, ExecutionFields.OPENED_AT));
    incident.setError(source.getString(ExecutionFields.ERROR));
    incident.setUncertainRecipient(uncertainRecipient);
    return incident;
  }

  private static Attempt attempt(Document source) {
    Attempt attempt = new Attempt();
    attempt.setStep(source.getString(ExecutionFields.STEP));
    attempt.setAttempt(source.getInteger(ExecutionFields.ATTEMPT));
    attempt.setStartedAt(instant(source, ExecutionFields.STARTED_AT));
    attempt.setEndedAt(instant(source, ExecutionFields.ENDED_AT));
    attempt.setOutcome(source.getString(ExecutionFields.OUTCOME));
    attempt.setError(source.getString(ExecutionFields.ERROR));
    attempt.setWorkerRevision(source.getString(ExecutionFields.WORKER_REVISION));
    return attempt;
  }

  private static OperatorAction operatorAction(Document source) {
    OperatorAction action = new OperatorAction();
    action.setAction(source.getString(ExecutionFields.ACTION));
    action.setOperatorId(source.getString(ExecutionFields.OPERATOR_ID));
    action.setReason(source.getString(ExecutionFields.REASON));
    action.setPerformedAt(instant(source, ExecutionFields.PERFORMED_AT));
    action.setIncident(incident(source, null));
    return action;
  }

  private static Document document(Document parent, String field) {
    return Optional.ofNullable(parent.get(field, Document.class)).orElseGet(Document::new);
  }

  private static List<Document> documents(Document parent, String field) {
    return parent.getList(field, Document.class, List.of());
  }

  private static Instant instant(Document document, String field) {
    Date date = document.getDate(field);
    return date == null ? null : date.toInstant();
  }
}
