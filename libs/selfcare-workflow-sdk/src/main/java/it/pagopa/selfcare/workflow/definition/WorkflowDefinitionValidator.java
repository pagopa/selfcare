package it.pagopa.selfcare.workflow.definition;

import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException.Violation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Rules applied before a definition is published and again when a worker loads it. */
public final class WorkflowDefinitionValidator {

  static final int MAX_TRANSITIONS = 20;
  static final int MAX_STEPS = 30;

  private static final Pattern TENANT_ID = Pattern.compile("[A-Z][A-Z0-9_]{0,31}");
  private static final Pattern DEFINITION_ID = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
  private static final int MAX_DEFINITION_ID_LENGTH = 64;

  private WorkflowDefinitionValidator() {}

  /**
   * @return cases that are allowed but that a reviewer must confirm
   * @throws InvalidWorkflowDefinitionException with every violation found
   */
  public static List<String> validate(WorkflowDefinition definition) {
    List<Violation> violations = new ArrayList<>();
    checkIdentity(definition, violations);
    checkStructure(definition, violations);
    // The remaining rules need a complete structure.
    failIfAny(violations);

    checkEntries(definition, violations);
    checkSingleMatch(definition, violations);
    for (int i = 0; i < definition.transitions().size(); i++) {
      checkTransition(definition, i, violations);
    }
    checkPaths(definition, violations);
    failIfAny(violations);
    return warnings(definition);
  }

  private static void failIfAny(List<Violation> violations) {
    if (!violations.isEmpty()) {
      throw new InvalidWorkflowDefinitionException(violations);
    }
  }

  private static void checkIdentity(WorkflowDefinition definition, List<Violation> violations) {
    if (!Objects.equals(definition.schemaVersion(), WorkflowDefinition.CURRENT_SCHEMA_VERSION)) {
      violations.add(
          new Violation(
              1, "schemaVersion", "must be " + WorkflowDefinition.CURRENT_SCHEMA_VERSION));
    }
    if (definition.tenantId() == null || !TENANT_ID.matcher(definition.tenantId()).matches()) {
      violations.add(new Violation(1, "tenantId", "is missing or malformed"));
    }
    if (definition.definitionId() == null
        || definition.definitionId().length() > MAX_DEFINITION_ID_LENGTH
        || !DEFINITION_ID.matcher(definition.definitionId()).matches()) {
      violations.add(
          new Violation(1, "definitionId", "must be lowercase words separated by hyphens"));
    }
    if (definition.definitionVersion() == null || definition.definitionVersion() < 1) {
      violations.add(new Violation(1, "definitionVersion", "must be at least 1"));
    }
  }

  private static void checkStructure(WorkflowDefinition definition, List<Violation> violations) {
    if (definition.workflowType() == null) {
      violations.add(new Violation(1, "workflowType", "is required"));
    }
    if (definition.entryStates() == null || definition.entryStates().isEmpty()) {
      violations.add(new Violation(2, "entryStates", "is required"));
    }
    if (definition.transitions() == null || definition.transitions().isEmpty()) {
      violations.add(new Violation(1, "transitions", "is required"));
      return;
    }
    if (definition.transitions().size() > MAX_TRANSITIONS) {
      violations.add(new Violation(1, "transitions", "more than " + MAX_TRANSITIONS));
    }
    for (int i = 0; i < definition.transitions().size(); i++) {
      WorkflowTransition transition = definition.transitions().get(i);
      if (transition.from() == null
          || transition.on() == null
          || transition.to() == null
          || transition.steps() == null) {
        violations.add(new Violation(1, path(i), "from, on, steps and to are required"));
        continue;
      }
      if (transition.steps().size() > MAX_STEPS) {
        violations.add(new Violation(1, path(i) + ".steps", "more than " + MAX_STEPS));
      }
      for (int j = 0; j < transition.steps().size(); j++) {
        StepCode code = transition.steps().get(j).step();
        if (code == null || !code.isDefinable()) {
          violations.add(new Violation(1, path(i, j), "step is missing or reserved"));
        }
      }
    }
  }

  private static void checkEntries(WorkflowDefinition definition, List<Violation> violations) {
    WorkflowFamily family = definition.workflowType();
    Set<WorkflowStatus> seen = EnumSet.noneOf(WorkflowStatus.class);
    for (WorkflowStatus entry : definition.entryStates()) {
      Optional<WorkflowEvent> first = firstEvent(entry);
      if (!seen.add(entry)) {
        violations.add(new Violation(2, "entryStates", entry + " is repeated"));
      }
      if (first.isEmpty()) {
        violations.add(new Violation(2, "entryStates", entry + " is not an entry status"));
      } else if (definition.transitions().stream()
          .noneMatch(t -> t.from() == entry && t.on() == first.get())) {
        violations.add(
            new Violation(2, "entryStates", entry + " has no transition for " + first.get()));
      }
    }
    if (family.requiresProcessingRequested() && !seen.equals(EnumSet.of(WorkflowStatus.PENDING))) {
      violations.add(new Violation(8, "entryStates", family + " can only start in PENDING"));
    }
    if (!family.allowsProcessingRequested() && seen.contains(WorkflowStatus.PENDING)) {
      violations.add(new Violation(8, "entryStates", family + " cannot start in PENDING"));
    }
  }

  private static void checkSingleMatch(WorkflowDefinition definition, List<Violation> violations) {
    Map<String, Set<SigningOutcome>> outcomes = new HashMap<>();
    Set<String> unconditional = new HashSet<>();
    for (int i = 0; i < definition.transitions().size(); i++) {
      WorkflowTransition transition = definition.transitions().get(i);
      String key = transition.from() + "/" + transition.on();
      Set<SigningOutcome> used =
          outcomes.computeIfAbsent(key, ignored -> EnumSet.noneOf(SigningOutcome.class));
      boolean ambiguous =
          transition.when() == null
              ? !unconditional.add(key) || !used.isEmpty()
              : unconditional.contains(key) || !used.add(transition.when());
      if (ambiguous) {
        violations.add(new Violation(3, path(i), "another transition matches the same event"));
      }
    }
  }

  private static void checkTransition(
      WorkflowDefinition definition, int index, List<Violation> violations) {
    WorkflowTransition transition = definition.transitions().get(index);
    WorkflowFamily family = definition.workflowType();
    String path = path(index);

    if (transition.from() == WorkflowStatus.COMPLETED) {
      violations.add(new Violation(4, path, "COMPLETED cannot have outgoing transitions"));
    }
    if (!transition.on().isAllowedFrom(transition.from())) {
      violations.add(
          new Violation(1, path, transition.on() + " is never recorded in " + transition.from()));
    }
    if (transition.on() == WorkflowEvent.PROCESSING_REQUESTED
        && !family.allowsProcessingRequested()) {
      violations.add(new Violation(8, path, family + " cannot use PROCESSING_REQUESTED"));
    }
    if (transition.steps().isEmpty() && transition.to() != transition.from()) {
      violations.add(new Violation(5, path + ".steps", "can be empty only if to equals from"));
    }
    if (transition.when() != null) {
      if (transition.on() != WorkflowEvent.SIGNATURE_RECORDED) {
        violations.add(new Violation(7, path, "when is accepted only on SIGNATURE_RECORDED"));
      }
      if (transition.to() == WorkflowStatus.COMPLETED
          && transition.when() != SigningOutcome.ALL_SIGNATURES_COLLECTED) {
        violations.add(new Violation(8, path, "completes before all signatures are collected"));
      }
    } else if (family.requiresSigningDecision()
        && transition.on() == WorkflowEvent.SIGNATURE_RECORDED) {
      violations.add(new Violation(8, path, family + " needs a signing outcome in when"));
    }
    checkSteps(definition, index, violations);
  }

  private static void checkSteps(
      WorkflowDefinition definition, int index, List<Violation> violations) {
    WorkflowTransition transition = definition.transitions().get(index);
    Set<StepCode> seen = EnumSet.noneOf(StepCode.class);
    Set<WorkflowValue> available = EnumSet.noneOf(WorkflowValue.class);
    Map<StepCondition, Set<WorkflowValue>> conditional = new EnumMap<>(StepCondition.class);
    if (definition.workflowType().isInstitutionIdStored()) {
      available.add(WorkflowValue.INSTITUTION_ID);
    }

    for (int j = 0; j < transition.steps().size(); j++) {
      WorkflowStep step = transition.steps().get(j);
      String path = path(index, j);
      if (!seen.add(step.step())) {
        violations.add(new Violation(9, path, step.step() + " is repeated in the transition"));
      }
      if (step.when() != null && !step.step().allowedConditions().contains(step.when())) {
        violations.add(new Violation(7, path, step.step() + " does not accept " + step.when()));
      }
      if (step.onFailure() != null && !step.step().isOptionalAllowed()) {
        violations.add(new Violation(7, path, step.step() + " does not accept onFailure"));
      }
      if (step.step().isActivation() && transition.to() != WorkflowStatus.COMPLETED) {
        violations.add(
            new Violation(8, path, step.step() + " is accepted only in a transition to COMPLETED"));
      }

      Set<WorkflowValue> sameCondition =
          step.when() == null ? Set.of() : conditional.getOrDefault(step.when(), Set.of());
      for (WorkflowValue value : needs(step.step(), definition.workflowType(), transition)) {
        if (!available.contains(value) && !sameCondition.contains(value)) {
          violations.add(
              new Violation(
                  6, path, step.step() + " needs " + value.key() + " from an earlier step"));
        }
      }
      if (step.onFailure() == null) {
        if (step.when() == null) {
          available.addAll(step.step().produces());
        } else {
          conditional
              .computeIfAbsent(step.when(), ignored -> EnumSet.noneOf(WorkflowValue.class))
              .addAll(step.step().produces());
        }
      }
    }
  }

  /** Users keep a reference to the delegation of their aggregate, so it must already exist. */
  private static Set<WorkflowValue> needs(
      StepCode step, WorkflowFamily family, WorkflowTransition transition) {
    boolean delegated =
        family == WorkflowFamily.CONFIRMATION_AGGREGATE
            || transition.steps().stream().anyMatch(s -> s.step() == StepCode.CREATE_DELEGATION);
    if (step != StepCode.CREATE_USERS || !delegated) {
      return step.needs();
    }
    Set<WorkflowValue> needs = EnumSet.of(WorkflowValue.DELEGATION_ID);
    needs.addAll(step.needs());
    return needs;
  }

  /** Follows every path from the entry statuses, remembering which decisions were recorded. */
  private static void checkPaths(WorkflowDefinition definition, List<Violation> violations) {
    WorkflowFamily family = definition.workflowType();
    Set<WorkflowStatus> reached = EnumSet.noneOf(WorkflowStatus.class);
    // Each position with the part of the definition that led to it
    Map<Position, String> visited = new LinkedHashMap<>();
    Map<Position, Set<Position>> previous = new HashMap<>();
    Map<String, Violation> pathViolations = new LinkedHashMap<>();
    Deque<Position> queue = new ArrayDeque<>();
    for (WorkflowStatus entry : definition.entryStates()) {
      Position position = new Position(entry, true, false, false);
      visited.put(position, "entryStates");
      queue.add(position);
    }

    while (!queue.isEmpty()) {
      Position position = queue.remove();
      reached.add(position.status());
      for (int i = 0; i < definition.transitions().size(); i++) {
        WorkflowTransition transition = definition.transitions().get(i);
        boolean processing = transition.on() == WorkflowEvent.PROCESSING_REQUESTED;
        if (transition.from() != position.status() || !position.accepts(transition.on())) {
          continue;
        }
        Position next = position.after(transition, family);
        if (next.status() == WorkflowStatus.COMPLETED) {
          if (family.requiresApproval() && !next.approved()) {
            pathViolations.putIfAbsent(
                i + "approval", new Violation(8, path(i), family + " completes without approval"));
          }
          if (family.requiresSignature() && !next.signed() && !processing) {
            pathViolations.putIfAbsent(
                i + "signature",
                new Violation(8, path(i), family + " completes without signature"));
          }
        }
        if (family.requiresApproval()
            && !next.approved()
            && transition.steps().stream().anyMatch(step -> step.step().isContract())) {
          pathViolations.putIfAbsent(
              i + "contract",
              new Violation(8, path(i), family + " produces the contract before approval"));
        }
        previous.computeIfAbsent(next, ignored -> new HashSet<>()).add(position);
        if (visited.putIfAbsent(next, path(i)) == null) {
          queue.add(next);
        }
      }
    }

    violations.addAll(pathViolations.values());
    for (int i = 0; i < definition.transitions().size(); i++) {
      if (!reached.contains(definition.transitions().get(i).from())) {
        violations.add(new Violation(4, path(i), "from cannot be reached"));
      }
    }
    if (!reached.contains(WorkflowStatus.COMPLETED)) {
      violations.add(new Violation(4, "transitions", "COMPLETED cannot be reached"));
      return;
    }
    Set<Position> completing = leadingToCompleted(visited.keySet(), previous);
    visited.entrySet().stream()
        .filter(entry -> !completing.contains(entry.getKey()))
        .map(
            entry ->
                new Violation(
                    4, entry.getValue(), entry.getKey().status() + " cannot reach COMPLETED"))
        .distinct()
        .forEach(violations::add);
  }

  private static Set<Position> leadingToCompleted(
      Set<Position> visited, Map<Position, Set<Position>> previous) {
    Set<Position> completing = new HashSet<>();
    Deque<Position> queue = new ArrayDeque<>();
    visited.stream().filter(p -> p.status() == WorkflowStatus.COMPLETED).forEach(queue::add);
    while (!queue.isEmpty()) {
      Position position = queue.remove();
      if (completing.add(position)) {
        queue.addAll(previous.getOrDefault(position, Set.of()));
      }
    }
    return completing;
  }

  private static List<String> warnings(WorkflowDefinition definition) {
    Map<WorkflowStatus, Set<SigningOutcome>> mapped = new EnumMap<>(WorkflowStatus.class);
    definition.transitions().stream()
        .filter(transition -> transition.when() != null)
        .forEach(
            transition ->
                mapped
                    .computeIfAbsent(
                        transition.from(), ignored -> EnumSet.noneOf(SigningOutcome.class))
                    .add(transition.when()));
    List<String> warnings = new ArrayList<>();
    mapped.forEach(
        (status, outcomes) ->
            EnumSet.complementOf(EnumSet.copyOf(outcomes))
                .forEach(
                    missing ->
                        warnings.add(
                            "SIGNATURE_RECORDED in "
                                + status
                                + " has no transition for "
                                + missing)));
    return List.copyOf(warnings);
  }

  private static Optional<WorkflowEvent> firstEvent(WorkflowStatus entry) {
    return switch (entry) {
      case REQUEST -> Optional.of(WorkflowEvent.REQUEST_SUBMITTED);
      case PENDING -> Optional.of(WorkflowEvent.PROCESSING_REQUESTED);
      default -> Optional.empty();
    };
  }

  private static String path(int transition) {
    return "transitions[" + transition + "]";
  }

  private static String path(int transition, int step) {
    return path(transition) + ".steps[" + step + "]";
  }

  private record Position(WorkflowStatus status, boolean first, boolean approved, boolean signed) {

    /** Every event but the signature has a single command for each onboarding. */
    private boolean accepts(WorkflowEvent event) {
      return switch (event) {
        case REQUEST_SUBMITTED, PROCESSING_REQUESTED -> first;
        case APPROVAL_RECORDED -> !approved;
        case SIGNATURE_RECORDED -> true;
      };
    }

    /**
     * A signature counts only when no other one is missing and, where approval is required, only if
     * it comes after it.
     */
    private Position after(WorkflowTransition transition, WorkflowFamily family) {
      boolean nowApproved = approved || transition.on() == WorkflowEvent.APPROVAL_RECORDED;
      boolean validSignature =
          transition.on() == WorkflowEvent.SIGNATURE_RECORDED
              && (transition.when() == null
                  || transition.when() == SigningOutcome.ALL_SIGNATURES_COLLECTED)
              && (approved || !family.requiresApproval());
      return new Position(transition.to(), false, nowApproved, signed || validSignature);
    }
  }
}
