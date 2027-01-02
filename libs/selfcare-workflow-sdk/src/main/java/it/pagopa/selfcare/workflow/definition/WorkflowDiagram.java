package it.pagopa.selfcare.workflow.definition;

/** Mermaid diagram generated for reviewers. It is never a source. */
public final class WorkflowDiagram {

  private static final String INDENT = "    ";

  private WorkflowDiagram() {}

  public static String of(WorkflowDefinition definition) {
    StringBuilder diagram = new StringBuilder("stateDiagram-v2\n");
    definition
        .entryStates()
        .forEach(entry -> diagram.append(INDENT).append("[*] --> ").append(entry).append('\n'));
    for (WorkflowTransition transition : definition.transitions()) {
      int steps = transition.steps().size();
      diagram
          .append(INDENT)
          .append(transition.from())
          .append(" --> ")
          .append(transition.to())
          .append(": ")
          .append(transition.on());
      if (transition.when() != null) {
        diagram.append(", ").append(transition.when());
      }
      diagram.append(" (").append(steps).append(steps == 1 ? " step)\n" : " steps)\n");
    }
    return diagram.append(INDENT).append("COMPLETED --> [*]\n").toString();
  }
}
