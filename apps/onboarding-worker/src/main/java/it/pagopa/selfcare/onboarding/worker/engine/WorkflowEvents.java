package it.pagopa.selfcare.onboarding.worker.engine;

import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Structured log events of the worker. The alerts are based on them, so the names are a contract.
 * They carry identifiers, codes and class names only.
 */
@Slf4j
@ApplicationScoped
public class WorkflowEvents {

  private static final String EXECUTION =
      "tenant={} onboardingId={} commandId={} correlationId={} ";

  public void claimed(Execution execution) {
    log.info(
        "event=execution_claimed " + EXECUTION + "generation={} leaseExpiries={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        execution.leaseGeneration(),
        execution.leaseExpiries());
  }

  public void stepCompleted(Execution execution, String step, long millis) {
    log.info(
        "event=step_completed " + EXECUTION + "step={} durationMs={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        step,
        millis);
  }

  public void attemptFailed(
      Execution execution, String step, int attempt, String error, Instant nextAttemptAt) {
    log.warn(
        "event=attempt_failed " + EXECUTION + "step={} attempt={} error={} nextAttemptAt={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        step,
        attempt,
        error,
        nextAttemptAt);
  }

  public void optionalStepFailed(Execution execution, String step, String error) {
    log.error(
        "event=optional_step_failed " + EXECUTION + "step={} error={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        step,
        error);
  }

  public void incidentOpened(
      Execution execution, IncidentCause cause, String step, String error) {
    log.error(
        "event=incident_opened " + EXECUTION + "cause={} step={} error={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        cause,
        step,
        error);
  }

  public void closed(Execution execution, ExecutionStatus status, String reason) {
    log.info(
        "event=execution_closed " + EXECUTION + "status={} reason={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        status,
        reason);
  }

  /** One aggregate that ends without its onboarding. The parent goes on. */
  public void notificationFailed(Execution execution, String step, String recipient) {
    log.error(
        "event=notification_failed " + EXECUTION + "step={} recipient={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        step,
        recipient);
  }

  public void childFailed(Execution execution, int index, String childId, String reason) {
    log.error(
        "event=child_failed " + EXECUTION + "index={} childId={} reason={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        index,
        childId,
        reason);
  }

  public void childrenCompleted(Execution execution, int succeeded, int failed, int skipped) {
    log.info(
        "event=children_completed " + EXECUTION + "succeeded={} failed={} skipped={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        succeeded,
        failed,
        skipped);
  }

  public void leaseLost(Execution execution) {
    log.warn(
        "event=lease_lost " + EXECUTION + "generation={}",
        execution.tenantId(),
        execution.onboardingId(),
        execution.commandId(),
        execution.correlationId(),
        execution.leaseGeneration());
  }

  public void backlog(String tenantId, Map<ExecutionStatus, Long> open, long oldestDueSeconds) {
    log.info(
        "event=backlog tenant={} open={} oldestDueSeconds={}", tenantId, open, oldestDueSeconds);
  }

  /** Something the worker could not do for a tenant and will try again by itself. */
  public void passFailed(String phase, String tenantId, Throwable failure) {
    log.error(
        "event=worker_pass_failed phase={} tenant={} error={}",
        phase,
        tenantId,
        FailureKind.describe(failure));
  }

  /** The command is still pending but its execution has ended: somebody must look at it. */
  public void commandNotApplied(String tenantId, String onboardingId, String commandId) {
    log.error(
        "event=command_not_applied tenant={} onboardingId={} commandId={}",
        tenantId,
        onboardingId,
        commandId);
  }

  public void recovered(String action, String tenantId, String onboardingId) {
    log.warn("event=recovered action={} tenant={} onboardingId={}", action, tenantId, onboardingId);
  }
}
