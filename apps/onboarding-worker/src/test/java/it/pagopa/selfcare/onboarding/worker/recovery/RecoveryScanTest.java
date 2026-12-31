package it.pagopa.selfcare.onboarding.worker.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.ExecutionStatus;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.openapi.quarkus.document_json.model.DocumentResponse;

@QuarkusTest
class RecoveryScanTest extends WorkerTest {

  @Inject RecoveryScan recoveryScan;

  @Test
  void run_addsTheMissingExecutions() {
    Command command = store(usersPg(ID), CommandState.READY, minutesAgo(2));

    recoveryScan.run();

    assertEquals("READY", storedExecution(command).getString("status"));
    runAll();
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_leavesARecentCommandToItsProducer() {
    Command command = store(usersPg(ID), CommandState.READY, Instant.now());

    recoveryScan.run();

    assertNull(storedExecution(command));
  }

  @Test
  void run_findsTheCommandsStoredAfterTheLastScan() {
    recoveryScan.run();
    Command command = store(usersPg(ID), CommandState.READY, minutesAgo(5));

    recoveryScan.run();

    assertEquals("READY", storedExecution(command).getString("status"));
  }

  @Test
  void run_doesNotReopenAnExecution() {
    Command command = store(usersPg(ID), CommandState.READY, minutesAgo(2));
    executions.enqueue(ID, command, Instant.now());
    executions.close(
        claim().orElseThrow(), ExecutionStatus.SUPERSEDED, "COMMAND_REPLACED", Instant.now());

    recoveryScan.run();

    assertEquals("SUPERSEDED", storedExecution(command).getString("status"));
    assertTrue(claim().isEmpty());
  }

  @Test
  void run_ignoresTheOnboardingsOfTheFunction() {
    Command command = store(usersPg(ID), CommandState.READY, minutesAgo(2));
    collections.onboardings().updateOne(Filters.eq("_id", ID), Updates.set("engine", "DURABLE"));

    recoveryScan.run();

    assertNull(storedExecution(command));
  }

  @Test
  void run_onlyLooksAtTheCurrentTenant() {
    Command command = store(usersPg(ID), CommandState.READY, minutesAgo(2));

    inTenant(
        "AR",
        () -> {
          recoveryScan.run();
          return null;
        });

    assertNull(storedExecution(command));
  }

  @Test
  void run_confirmsASignatureWhoseDocumentIsStored() {
    Command command = store(signature(ID), CommandState.PREPARING, minutesAgo(6));
    when(documentService.getDocumentByOnboardingIdOrNull(ID)).thenReturn(document(1));

    recoveryScan.run();

    assertEquals("READY", pendingCommand(ID).getString("state"));
    assertTrue(pendingCommand(ID).getDate("recordedAt").toInstant().isAfter(minutesAgo(1)));
    assertEquals("READY", storedExecution(command).getString("status"));
  }

  @Test
  void run_releasesASignatureWhoseDocumentIsNotStored() {
    Command command = store(signature(ID), CommandState.PREPARING, minutesAgo(6));
    when(documentService.getDocumentByOnboardingIdOrNull(ID)).thenReturn(document(0));

    recoveryScan.run();

    assertNull(pendingCommand(ID));
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    assertNull(storedExecution(command));
  }

  @Test
  void run_waitsForARecentReservation() {
    store(signature(ID), CommandState.PREPARING, minutesAgo(3));

    recoveryScan.run();

    assertEquals("PREPARING", pendingCommand(ID).getString("state"));
    Mockito.verifyNoInteractions(documentService);
  }

  @Test
  void run_failsAnImportWithoutItsContract() {
    Command command =
        store(
            onboarding(ID, WorkflowType.IMPORT, OnboardingStatus.PENDING),
            CommandState.PREPARING,
            minutesAgo(6));

    recoveryScan.run();
    recoveryScan.run();

    assertEquals("FAILED", storedOnboarding(ID).getString("status"));
    assertEquals("PREPARING", pendingCommand(ID).getString("state"));
    Document execution = storedExecution(command);
    assertEquals("NEEDS_REVIEW", execution.getString("status"));
    assertEquals(
        "PREPARATION", execution.get("incident", Document.class).getString("step"));
    assertFalse(execution.get("incident", Document.class).containsKey("failurePending"));
    assertTrue(claim().isEmpty());
  }

  @Test
  void run_confirmsAnImportWithItsContract() {
    Command command =
        store(
            onboarding(ID, WorkflowType.IMPORT, OnboardingStatus.PENDING),
            CommandState.PREPARING,
            minutesAgo(6));
    when(documentService.getDocumentByOnboardingIdOrNull(ID)).thenReturn(document(1));

    recoveryScan.run();

    assertEquals("READY", pendingCommand(ID).getString("state"));
    assertEquals("READY", storedExecution(command).getString("status"));
  }

  @Test
  void run_continuesAfterAnOnboardingThatCannotBeChecked() {
    store(signature("broken"), CommandState.PREPARING, minutesAgo(7));
    store(signature(ID), CommandState.PREPARING, minutesAgo(6));
    when(documentService.getDocumentByOnboardingIdOrNull("broken"))
        .thenThrow(new GenericOnboardingException("not available"));
    when(documentService.getDocumentByOnboardingIdOrNull(ID)).thenReturn(document(1));

    recoveryScan.run();

    assertEquals("PREPARING", pendingCommand("broken").getString("state"));
    assertEquals("READY", pendingCommand(ID).getString("state"));
  }

  @Test
  void run_showsAnIncidentThatTheWorkerCouldNotReport() {
    Command command = accept(usersPg(ID), CommandEvent.PROCESSING_REQUESTED);
    Execution execution = claim().orElseThrow();
    executions.openIncident(
        execution,
        IncidentCause.RETRIES_EXHAUSTED,
        "CREATE_USERS",
        5,
        "error",
        null,
        Instant.now());
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));

    recoveryScan.run();

    assertEquals("FAILED", storedOnboarding(ID).getString("status"));
    assertFalse(
        storedExecution(command).get("incident", Document.class).containsKey("failurePending"));
  }

  @Test
  void run_anOldIncidentDoesNotFailANewCommand() {
    accept(usersPg(ID), CommandEvent.PROCESSING_REQUESTED);
    executions.openIncident(
        claim().orElseThrow(),
        IncidentCause.RETRIES_EXHAUSTED,
        "CREATE_USERS",
        5,
        "error",
        null,
        Instant.now());
    collections
        .onboardings()
        .updateOne(
            Filters.eq("_id", ID),
            Updates.combine(
                Updates.set("status", "REJECTED"),
                Updates.inc("revision", 1L),
                Updates.set("pendingCommand.commandId", ID + "-rejection")));

    recoveryScan.run();

    assertEquals("REJECTED", storedOnboarding(ID).getString("status"));
  }

  private Command store(Onboarding onboarding, CommandState state, Instant recordedAt) {
    CommandEvent event =
        onboarding.getWorkflowType() == WorkflowType.USERS
            ? CommandEvent.SIGNATURE_RECORDED
            : CommandEvent.PROCESSING_REQUESTED;
    Command command = command(onboarding, event, state, recordedAt);
    onboardings.insertAssigned(onboarding, javaPlan(onboarding.getWorkflowType()), command);
    return command;
  }

  private static Onboarding usersPg(String id) {
    return onboarding(id, WorkflowType.USERS_PG, OnboardingStatus.PENDING);
  }

  private static Onboarding signature(String id) {
    return onboarding(id, WorkflowType.USERS, OnboardingStatus.PENDING);
  }

  private static DocumentResponse document(int signingStep) {
    DocumentResponse document = new DocumentResponse();
    document.setSigningStep(signingStep);
    return document;
  }

  private Document pendingCommand(String id) {
    return storedOnboarding(id).get("pendingCommand", Document.class);
  }

  private static Instant minutesAgo(int minutes) {
    return Instant.now().minus(Duration.ofMinutes(minutes));
  }
}
