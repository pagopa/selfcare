package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import java.util.Optional;
import java.util.Set;
import org.bson.Document;

/** Fields of an onboarding that decide what the worker can do. */
public record OnboardingRecord(Document document) {

  /** Statuses that no command can change any more. */
  private static final Set<String> FINAL_STATUSES = Set.of("REJECTED", "DELETED");

  public String id() {
    return document.getString(ExecutionFields.ID);
  }

  public String status() {
    return document.getString(WorkflowFields.STATUS);
  }

  public String engine() {
    return document.getString(WorkflowFields.ENGINE);
  }

  public String productId() {
    return document.getString("productId");
  }

  public String workflowType() {
    return document.getString("workflowType");
  }

  public String planSource() {
    return document.getString(WorkflowFields.PLAN_SOURCE);
  }

  public String definitionId() {
    return document.getString(WorkflowFields.DEFINITION_ID);
  }

  public Integer definitionVersion() {
    return document.getInteger(WorkflowFields.DEFINITION_VERSION);
  }

  public boolean isActivated() {
    return document.get("activatedAt") != null;
  }

  public long revision() {
    return document.get(WorkflowFields.REVISION) instanceof Number revision
        ? revision.longValue()
        : -1;
  }

  public String lastAppliedCommandId() {
    return document.getString(WorkflowFields.LAST_APPLIED_COMMAND_ID);
  }

  public Optional<Command> command() {
    return Optional.ofNullable(document.get(WorkflowFields.PENDING_COMMAND, Document.class))
        .map(Command::fromDocument);
  }

  public static boolean isFinal(String status) {
    return FINAL_STATUSES.contains(status);
  }
}
