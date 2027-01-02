package it.pagopa.selfcare.workflow.plan;

import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.definition.WorkflowTransition;
import java.util.List;
import java.util.function.Supplier;

/** Selects the only transition that matches a status and an event. */
public final class TransitionResolver {

  private TransitionResolver() {}

  /**
   * @param signingDecision called only when the transitions depend on it, because it reads the
   *     latest document from another service
   */
  public static Selection resolve(
      WorkflowDefinition plan,
      WorkflowStatus status,
      WorkflowEvent event,
      Supplier<SigningOutcome> signingDecision) {
    List<WorkflowTransition> candidates =
        plan.transitions().stream()
            .filter(transition -> transition.from() == status && transition.on() == event)
            .toList();
    if (candidates.isEmpty()) {
      throw new NoMatchingTransitionException(event + " has no transition in " + status);
    }
    if (candidates.stream().allMatch(transition -> transition.when() == null)) {
      if (candidates.size() > 1) {
        throw new NoMatchingTransitionException(event + " is ambiguous in " + status);
      }
      return new Selection(plan.transitions().indexOf(candidates.get(0)), candidates.get(0), null);
    }
    SigningOutcome outcome = signingDecision.get();
    WorkflowTransition selected =
        candidates.stream()
            .filter(transition -> transition.when() == outcome)
            .findFirst()
            .orElseThrow(
                () ->
                    new NoMatchingTransitionException(
                        event + " in " + status + " has no transition for " + outcome));
    return new Selection(plan.transitions().indexOf(selected), selected, outcome);
  }

  /**
   * @param index position of the transition in the immutable plan
   * @param outcome decision used to select it, null when none was needed
   */
  public record Selection(int index, WorkflowTransition transition, SigningOutcome outcome) {}
}
