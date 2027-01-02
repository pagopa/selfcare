package it.pagopa.selfcare.onboarding.worker.recovery;

import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.engine.FailureReporter;
import it.pagopa.selfcare.onboarding.worker.engine.WorkflowEvents;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.openapi.quarkus.document_json.model.DocumentResponse;

/**
 * Completes what a stopped process left halfway: commands without an execution, documents uploaded
 * without a confirmation, incidents not yet shown on the onboarding. Every write is conditional, so
 * more than one replica can run it at the same time.
 */
@ApplicationScoped
@RequiredArgsConstructor
public class RecoveryScan {

  static final String PREPARATION = "PREPARATION";

  private final ExecutionStore executions;
  private final OnboardingStore onboardings;
  private final DocumentService documentService;
  private final FailureReporter failureReporter;
  private final WorkflowEvents events;
  private final WorkerConfig config;

  /** Needs a tenant in the context. */
  public void run() {
    runPhase("recover_commands", this::enqueueMissingExecutions);
    runPhase("recover_preparations", this::resolvePreparations);
    runPhase("recover_failures", this::reportFailures);
  }

  private void runPhase(String name, Runnable phase) {
    try {
      phase.run();
    } catch (RuntimeException exception) {
      events.passFailed(name, TenantContext.requiredTenant(), exception);
    }
  }

  private void enqueueMissingExecutions() {
    Instant now = Instant.now();
    Instant from =
        executions
            .scanPosition()
            .map(position -> position.minus(config.recovery().overlap()))
            .orElse(Instant.EPOCH);
    Instant to = now.minus(config.recovery().grace());
    onboardings.forEachReadyCommand(
        from, to, config.recovery().pageSize(), this::enqueueMissing);
    executions.saveScanPosition(to, now);
  }

  private void enqueueMissing(List<OnboardingRecord> page) {
    Map<String, ExecutionStatus> statuses =
        executions.statuses(page.stream().map(RecoveryScan::executionId).toList());
    for (OnboardingRecord onboarding : page) {
      Command command = onboarding.command().orElseThrow();
      ExecutionStatus status = statuses.get(executionId(onboarding));
      if (status == null) {
        if (executions.enqueue(onboarding.id(), command, Instant.now())) {
          recovered("EXECUTION_ENQUEUED", onboarding);
        }
      } else if (status == ExecutionStatus.SUPERSEDED) {
        events.commandNotApplied(
            TenantContext.requiredTenant(), onboarding.id(), command.id());
      }
    }
  }

  private void resolvePreparations() {
    Instant to = Instant.now().minus(config.recovery().preparingGrace());
    forEach(
        onboardings.withPreparingCommand(to, config.recovery().pageSize()),
        "recover_preparation",
        onboarding -> {
          Command command = onboarding.command().orElseThrow();
          if (CommandEvent.SIGNATURE_RECORDED.name().equals(command.event())) {
            resolveSignature(onboarding, command);
          } else {
            resolveImport(onboarding, command);
          }
        });
  }

  /** The document tells whether the signature was stored before the interruption. */
  private void resolveSignature(OnboardingRecord onboarding, Command command) {
    int collected =
        document(onboarding).map(DocumentResponse::getSigningStep).orElse(0);
    if (command.id().equals(WorkflowIds.signatureCommandId(onboarding.id(), signingStep(command)))
        && collected >= signingStep(command)) {
      confirm(onboarding, command);
    } else if (onboardings.discardPreparing(onboarding.id(), command)) {
      recovered("SIGNATURE_DISCARDED", onboarding);
    }
  }

  private static int signingStep(Command command) {
    return Integer.parseInt(command.id().substring(command.id().lastIndexOf('-') + 1));
  }

  /** Without its contract an import can only be closed, and sent again by the caller. */
  private void resolveImport(OnboardingRecord onboarding, Command command) {
    if (document(onboarding).isPresent()) {
      confirm(onboarding, command);
    } else if (executions.enqueueForReview(
        onboarding.id(),
        command,
        IncidentCause.PERMANENT_FAILURE,
        PREPARATION,
        "Contract not stored",
        Instant.now())) {
      recovered("IMPORT_FAILED", onboarding);
    }
  }

  private void confirm(OnboardingRecord onboarding, Command command) {
    if (onboardings.markReady(onboarding.id(), command, Instant.now())) {
      executions.enqueue(onboarding.id(), command, Instant.now());
      recovered("PREPARATION_CONFIRMED", onboarding);
    }
  }

  private void reportFailures() {
    for (Execution execution : executions.unreportedFailures(config.recovery().pageSize())) {
      try {
        failureReporter.report(execution);
      } catch (RuntimeException exception) {
        events.passFailed("recover_failure", execution.tenantId(), exception);
      }
    }
  }

  private Optional<DocumentResponse> document(OnboardingRecord onboarding) {
    return Optional.ofNullable(documentService.getDocumentByOnboardingIdOrNull(onboarding.id()));
  }

  /** One onboarding that cannot be handled does not stop the others. */
  private void forEach(
      List<OnboardingRecord> page, String phase, Consumer<OnboardingRecord> action) {
    for (OnboardingRecord onboarding : page) {
      try {
        action.accept(onboarding);
      } catch (RuntimeException exception) {
        events.passFailed(phase, TenantContext.requiredTenant(), exception);
      }
    }
  }

  private void recovered(String action, OnboardingRecord onboarding) {
    events.recovered(action, TenantContext.requiredTenant(), onboarding.id());
  }

  private static String executionId(OnboardingRecord onboarding) {
    return WorkflowIds.executionId(
        TenantContext.requiredTenant(),
        onboarding.id(),
        onboarding.command().orElseThrow().id());
  }
}
