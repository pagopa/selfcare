package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import java.util.List;
import org.bson.Document;

/**
 * Transition selected for a command. It is saved before the first step, so that a retry never
 * chooses again.
 *
 * @param index position in the plan, {@code -1} for work that is not described by a plan
 * @param signingInputs only when the transition depends on the signing decision
 */
public record PlannedTransition(
    int index,
    WorkflowStatus from,
    WorkflowStatus to,
    SigningOutcome outcome,
    SigningInputs signingInputs,
    List<PlannedStep> steps) {

  private static final String INDEX = "index";

  public PlannedTransition {
    steps = List.copyOf(steps);
  }

  Document toDocument() {
    Document document =
        new Document(INDEX, index)
            .append(ExecutionFields.FROM, from == null ? null : from.name())
            .append(ExecutionFields.TO, to == null ? null : to.name());
    if (outcome != null) {
      document.append(ExecutionFields.OUTCOME, outcome.name());
    }
    if (signingInputs != null) {
      document.append("signingInputs", signingInputs.toDocument());
    }
    return document.append(
        ExecutionFields.STEPS, steps.stream().map(PlannedStep::toDocument).toList());
  }

  /** The signing inputs are a record for the reader of the execution: they are not read back. */
  static PlannedTransition fromDocument(Document document) {
    String from = document.getString(ExecutionFields.FROM);
    String to = document.getString(ExecutionFields.TO);
    String outcome = document.getString(ExecutionFields.OUTCOME);
    return new PlannedTransition(
        document.getInteger(INDEX),
        from == null ? null : WorkflowStatus.valueOf(from),
        to == null ? null : WorkflowStatus.valueOf(to),
        outcome == null ? null : SigningOutcome.valueOf(outcome),
        null,
        document.getList(ExecutionFields.STEPS, Document.class).stream()
            .map(PlannedStep::fromDocument)
            .toList());
  }
}
