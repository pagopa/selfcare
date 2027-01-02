package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowValue;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.StepStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.stream.Stream;
import org.bson.Document;

/** Read-only view of a document of the executions collection. */
public record Execution(Document document) {

  public String id() {
    return document.getString(ExecutionFields.ID);
  }

  public String tenantId() {
    return document.getString(WorkflowFields.TENANT_ID);
  }

  public String onboardingId() {
    return document.getString(WorkflowFields.ONBOARDING_ID);
  }

  public String commandId() {
    return document.getString(WorkflowFields.COMMAND_ID);
  }

  public String event() {
    return document.getString(WorkflowFields.EVENT);
  }

  public String correlationId() {
    return document.getString(WorkflowFields.CORRELATION_ID);
  }

  public ExecutionStatus status() {
    return ExecutionStatus.valueOf(document.getString(WorkflowFields.STATUS));
  }

  public String leaseOwner() {
    return document.getString(ExecutionFields.LEASE_OWNER);
  }

  public long leaseGeneration() {
    return number(ExecutionFields.LEASE_GENERATION);
  }

  public int leaseExpiries() {
    return (int) number(ExecutionFields.LEASE_EXPIRIES);
  }

  public int attempts() {
    return (int) number(ExecutionFields.ATTEMPTS);
  }

  public Optional<Instant> startedAt() {
    return Optional.ofNullable(document.getDate(ExecutionFields.STARTED_AT)).map(Date::toInstant);
  }

  public Optional<Instant> mismatchSince() {
    return Optional.ofNullable(document.getDate(ExecutionFields.MISMATCH_SINCE))
        .map(Date::toInstant);
  }

  /** Time that identifies the open incident. */
  public Instant incidentOpenedAt() {
    return document.get(ExecutionFields.INCIDENT, Document.class)
        .getDate(ExecutionFields.OPENED_AT)
        .toInstant();
  }

  /** Whether the open incident is about this command, not resumed by an operator since then. */
  public boolean isStoppedOn(Command command) {
    Date recordedAt =
        document.get(ExecutionFields.INCIDENT, Document.class)
            .getDate(ExecutionFields.COMMAND_RECORDED_AT);
    return commandId().equals(command.id())
        && recordedAt != null
        && recordedAt.toInstant().equals(command.recordedAt());
  }

  /** Whether the onboarding was already activated when this execution started. */
  public boolean activatedAtPresent() {
    return document.getBoolean(ExecutionFields.ACTIVATED_AT_PRESENT, false);
  }

  public Optional<PlannedTransition> transition() {
    return Optional.ofNullable(document.get(ExecutionFields.TRANSITION, Document.class))
        .map(PlannedTransition::fromDocument);
  }

  public StepStatus stepStatus(StepCode code) {
    return step(code)
        .map(step -> step.getString(WorkflowFields.STATUS))
        .map(StepStatus::valueOf)
        .orElse(StepStatus.PENDING);
  }

  /** Copy of the progress saved by an unfinished step. */
  public Document progress(StepCode code) {
    return step(code)
        .map(step -> step.get(ExecutionFields.PROGRESS, Document.class))
        .map(Document::new)
        .orElseGet(Document::new);
  }

  /** Value produced by a step of this execution that has already completed. */
  public Optional<String> output(WorkflowValue value) {
    return steps()
        .map(step -> step.get(ExecutionFields.OUTPUTS, Document.class))
        .filter(outputs -> outputs != null && outputs.get(value.key()) != null)
        .map(outputs -> outputs.getString(value.key()))
        .findFirst();
  }

  /** Step that started a delivery whose outcome is unknown. */
  public Optional<StepCode> uncertainStep() {
    return transition().stream()
        .flatMap(transition -> transition.steps().stream())
        .map(PlannedStep::code)
        .filter(code -> stepStatus(code) == StepStatus.PENDING)
        .filter(code -> progress(code).get(ExecutionFields.SENDING) != null)
        .findFirst();
  }

  private Optional<Document> step(StepCode code) {
    return Optional.ofNullable(document.get(ExecutionFields.STEPS, Document.class))
        .map(steps -> steps.get(code.name(), Document.class));
  }

  private Stream<Document> steps() {
    return Optional.ofNullable(document.get(ExecutionFields.STEPS, Document.class)).stream()
        .flatMap(steps -> steps.values().stream())
        .map(Document.class::cast);
  }

  private long number(String field) {
    return document.get(field) instanceof Number value ? value.longValue() : 0;
  }
}
