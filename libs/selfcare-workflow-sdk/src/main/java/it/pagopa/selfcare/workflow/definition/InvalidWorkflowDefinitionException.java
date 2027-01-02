package it.pagopa.selfcare.workflow.definition;

import java.util.List;
import java.util.stream.Collectors;

public class InvalidWorkflowDefinitionException extends RuntimeException {

  private final transient List<Violation> violations;

  public InvalidWorkflowDefinitionException(List<Violation> violations) {
    super(
        violations.stream()
            .map(violation -> violation.path() + ": " + violation.message())
            .collect(Collectors.joining("; ", "Invalid workflow definition: ", "")));
    this.violations = List.copyOf(violations);
  }

  public List<Violation> violations() {
    return violations;
  }

  /**
   * @param rule number of the validation rule in the specification
   * @param path position in the document
   */
  public record Violation(int rule, String path, String message) {}
}
