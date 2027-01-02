package it.pagopa.selfcare.onboarding.worker.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.mockito.InjectSpy;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.onboarding.exception.UncertainMailDeliveryException;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.LeaseLostException;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingRecord;
import it.pagopa.selfcare.onboarding.worker.execution.PinnedPlan;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.IncidentCause;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.List;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ManagingInstitution;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

@QuarkusTest
class ExecutionRunnerTest extends WorkerTest {

  @Inject FailureReporter failureReporter;
  @InjectSpy WorkflowEvents events;

  @Test
  void run_appliesTheCommandOnce() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);

    runOnce();

    InOrder order = inOrder(completionService);
    order.verify(completionService).persistUsers(any());
    order.verify(completionService).persistActivatedAt(any());
    Document onboarding = storedOnboarding(ID);
    assertEquals("COMPLETED", onboarding.getString("status"));
    assertEquals(1L, onboarding.getLong("revision"));
    assertEquals(command.id(), onboarding.getString("lastAppliedCommandId"));
    assertFalse(onboarding.containsKey("pendingCommand"));
    Document execution = storedExecution(command);
    assertEquals("SUCCEEDED", execution.getString("status"));
    assertFalse(execution.containsKey("nextAttemptAt"));
    assertFalse(execution.containsKey("leaseOwner"));
    assertEquals(
        List.of("CREATE_USERS", "STORE_ACTIVATED_AT"),
        execution.getList("history", Document.class).stream()
            .map(attempt -> attempt.getString("step"))
            .toList());
    assertTrue(claim().isEmpty());
  }

  @Test
  void run_doesNotRepeatTheStepsCompletedByAStoppedWorker() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    Execution first = claimByStoppedWorker();
    // The second step is reached, then the process ends before it can write anything.
    doAnswer(
            invocation -> {
              stopWorkerOf(first);
              return null;
            })
        .doNothing()
        .when(completionService)
        .persistActivatedAt(any());

    runner.run(first, () -> false);
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    runOnce();

    verify(completionService, times(1)).persistUsers(any());
    verify(completionService, times(2)).persistActivatedAt(any());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertEquals("SUCCEEDED", storedExecution(command).getString("status"));
  }

  @Test
  void run_onlyClosesTheExecutionWhenTheResultWasAlreadyWritten() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    executions.committing(claimByStoppedWorker(), Instant.now());
    onboardings.commit(ID, command, "COMPLETED");

    runOnce();

    Mockito.verifyNoInteractions(completionService);
    assertEquals(1L, storedOnboarding(ID).getLong("revision"));
    assertEquals("SUCCEEDED", storedExecution(command).getString("status"));
  }

  @Test
  void update_isRefusedToAWorkerThatLostItsLease() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    Execution stale = claimByStoppedWorker();
    Execution current = claim().orElseThrow();
    Instant now = Instant.now();

    assertThrows(LeaseLostException.class, () -> executions.committing(stale, now));

    assertEquals("RUNNING", storedExecution(command).getString("status"));
    assertEquals(stale.leaseGeneration() + 1, current.leaseGeneration());
    assertEquals(1, current.leaseExpiries());
  }

  @Test
  void run_opensAnIncidentWhenTheWorkerKeepsStopping() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    claimByStoppedWorker();
    claimByStoppedWorker();
    claimByStoppedWorker();

    runOnce();

    Mockito.verifyNoInteractions(completionService);
    assertIncident(command, IncidentCause.REPEATED_CRASH, "TRANSITION_SELECTION");
    assertEquals("FAILED", storedOnboarding(ID).getString("status"));
  }

  @ParameterizedTest
  @CsvSource({"REJECTED", "DELETED", "OVERRIDDEN"})
  void run_stopsWhenTheOnboardingIsClosedDuringAStep(String status) {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doAnswer(
            invocation ->
                collections
                    .onboardings()
                    .updateOne(
                        Filters.eq("_id", ID),
                        Updates.combine(
                            Updates.set("status", status),
                            Updates.inc("revision", 1L),
                            Updates.unset("pendingCommand"))))
        .when(completionService)
        .persistUsers(any());

    runOnce();
    // The first mismatch can come from a read older than the command: it has to last.
    assertEquals("RETRY_WAIT", storedExecution(command).getString("status"));
    runOnce();

    verify(completionService, never()).persistActivatedAt(any());
    assertEquals(status, storedOnboarding(ID).getString("status"));
    assertEquals("SUPERSEDED", storedExecution(command).getString("status"));
    assertEquals("COMMAND_REPLACED", storedExecution(command).getString("closeReason"));
  }

  @Test
  void run_continuesWhenTheMismatchWasAnOldRead() {
    Onboarding onboarding = usersPg();
    Command command = command(onboarding, CommandEvent.PROCESSING_REQUESTED);
    executions.enqueue(ID, command, Instant.now());

    runOnce();
    onboardings.insertAssigned(onboarding, javaPlan(WorkflowType.USERS_PG), command);
    runOnce();

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertFalse(storedExecution(command).containsKey("mismatchSince"));
    assertEquals(0, storedExecution(command).getInteger("attempts"));
  }

  @Test
  void run_leavesTheOnboardingsOfTheFunctionAlone() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    collections.onboardings().updateOne(Filters.eq("_id", ID), Updates.unset("engine"));

    runAll();

    Mockito.verifyNoInteractions(completionService);
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    assertEquals("NOT_ASSIGNED_TO_WORKER", storedExecution(command).getString("closeReason"));
  }

  @Test
  void run_stopsOnAnUnknownEngine() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    collections.onboardings().updateOne(Filters.eq("_id", ID), Updates.set("engine", "OTHER"));

    runAll();

    assertIncident(command, IncidentCause.UNEXPECTED_ERROR, null);
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_retriesATemporaryFailure() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new GenericOnboardingException("not available"))
        .doNothing()
        .when(completionService)
        .persistUsers(any());

    runOnce();
    assertEquals("RETRY_WAIT", storedExecution(command).getString("status"));
    assertEquals(1, storedExecution(command).getInteger("attempts"));
    runOnce();

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertEquals(0, storedExecution(command).getInteger("attempts"));
  }

  @Test
  void run_opensAnIncidentAfterTheLastAttempt() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new GenericOnboardingException("body with the tax code RSSMRA80A01H501U"))
        .when(completionService)
        .persistUsers(any());

    runAll();

    verify(completionService, times(5)).persistUsers(any());
    assertIncident(command, IncidentCause.RETRIES_EXHAUSTED, "CREATE_USERS");
    Document onboarding = storedOnboarding(ID);
    assertEquals("FAILED", onboarding.getString("status"));
    // What is needed to resume stays there.
    assertEquals(0L, onboarding.getLong("revision"));
    assertEquals(
        command.id(), onboarding.get("pendingCommand", Document.class).getString("commandId"));
    assertFalse(storedExecution(command).toJson().contains("RSSMRA80A01H501U"));
  }

  @Test
  void run_doesNotRepeatARefusedRequest() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .when(completionService)
        .persistUsers(any());

    runAll();

    verify(completionService, times(1)).persistUsers(any());
    assertIncident(command, IncidentCause.PERMANENT_FAILURE, "CREATE_USERS");
    assertTrue(incident(command).getString("error").contains("HTTP 400"));
  }

  @Test
  void run_givesTheWorkBackWhenTheWorkerIsStopping() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);

    runner.run(claim().orElseThrow(), () -> true);

    Mockito.verifyNoInteractions(completionService);
    assertEquals("READY", storedExecution(command).getString("status"));
    runOnce();
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_neverSendsAgainAMailWithAnUnknownOutcome() {
    Command command = accept(forApprove(), CommandEvent.REQUEST_SUBMITTED);
    doThrow(new UncertainMailDeliveryException("timeout", new RuntimeException()))
        .when(onboardingService)
        .sendMailOnboardingApprove(any());

    runAll();

    verify(onboardingService, times(1)).sendMailOnboardingApprove(any());
    assertIncident(command, IncidentCause.UNCERTAIN_EFFECT, "SEND_APPROVAL_REQUEST");
    assertEquals("REQUEST", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_neverSendsAgainAMailInterruptedByAStop() {
    Command command = accept(forApprove(), CommandEvent.REQUEST_SUBMITTED);
    Execution first = claimByStoppedWorker();
    doAnswer(
            invocation -> {
              stopWorkerOf(first);
              return null;
            })
        .when(onboardingService)
        .sendMailOnboardingApprove(any());

    runner.run(first, () -> false);
    runAll();

    verify(onboardingService, times(1)).sendMailOnboardingApprove(any());
    assertIncident(command, IncidentCause.UNCERTAIN_EFFECT, "SEND_APPROVAL_REQUEST");
  }

  @ParameterizedTest
  @CsvSource({"true, 1", "false, 2"})
  void run_followsTheOperatorOnAMailWithAnUnknownOutcome(boolean delivered, int deliveries) {
    accept(forApprove(), CommandEvent.REQUEST_SUBMITTED);
    doThrow(new UncertainMailDeliveryException("timeout", new RuntimeException()))
        .doNothing()
        .when(onboardingService)
        .sendMailOnboardingApprove(any());
    runAll();
    String progress = "steps.SEND_APPROVAL_REQUEST.progress.";

    resumeAsOperator(
        delivered
            ? Updates.combine(
                Updates.unset(progress + "sending"), Updates.push(progress + "sent", "onboarding"))
            : Updates.unset(progress + "sending"));
    runAll();

    verify(onboardingService, times(deliveries)).sendMailOnboardingApprove(any());
    assertEquals("TOBEVALIDATED", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_afterAnOperatorResumesDoesNotRepeatTheCompletedSteps() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .doNothing()
        .when(completionService)
        .persistActivatedAt(any());
    runAll();
    assertIncident(command, IncidentCause.PERMANENT_FAILURE, "STORE_ACTIVATED_AT");

    resumeAsOperator(Updates.set("operatorActions", List.of(new Document("action", "RESUME"))));
    // Decided before the operator, for example by a recovery scan still in progress
    assertFalse(onboardings.fail(ID, command));
    runAll();

    verify(completionService, times(1)).persistUsers(any());
    verify(completionService, times(2)).persistActivatedAt(any());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertEquals("SUCCEEDED", storedExecution(command).getString("status"));
  }

  @Test
  void report_ofAnIncidentResumedInTheMeantimeChangesNothing() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .doNothing()
        .when(completionService)
        .persistUsers(any());
    runAll();
    // Read by a recovery scan just before the decision of the operator
    Execution stopped = new Execution(storedExecution(command));
    resumeAsOperator(Updates.set("operatorActions", List.of(new Document("action", "RESUME"))));

    failureReporter.report(stopped);

    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    runAll();
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
  }

  @Test
  void report_ofAnOldIncidentDoesNotHideANewOne() {
    Command command = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .when(completionService)
        .persistUsers(any());
    runAll();
    Execution old = new Execution(storedExecution(command));
    resumeAsOperator(Updates.set("operatorActions", List.of(new Document("action", "RESUME"))));
    executions.openIncident(
        claim().orElseThrow(),
        onboardings.find(ID).flatMap(OnboardingRecord::command).orElseThrow(),
        IncidentCause.RETRIES_EXHAUSTED,
        "CREATE_USERS",
        5,
        "error",
        null,
        Instant.now());

    failureReporter.report(old);

    assertEquals(
        true, storedExecution(command).get("incident", Document.class).get("failurePending"));
  }

  @Test
  void run_withoutANotificationOfUserMsContinuesAndRaisesAnAlert() {
    Command command =
        accept(
            onboarding(ID, WorkflowType.CONTRACT_REGISTRATION, OnboardingStatus.REQUEST),
            CommandEvent.REQUEST_SUBMITTED);
    when(onboardingService.sendMailRegistrationForUser(any()))
        .thenReturn(false)
        .thenThrow(new GenericOnboardingException("step interrupted"))
        .thenReturn(true);

    runAll();

    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    // The refused email is not sent again, not even when the step is repeated.
    verify(onboardingService, times(3)).sendMailRegistrationForUser(any());
    Document progress = step(command, StepCode.NOTIFY_USERS).get("progress", Document.class);
    assertEquals(List.of("user-1:MANAGER"), progress.getList("notSent", String.class));
    assertEquals(List.of("user-2:MANAGER"), progress.getList("sent", String.class));
    verify(events, times(1)).notificationFailed(any(), eq("NOTIFY_USERS"), eq("user-1:MANAGER"));
  }

  @Test
  void run_afterARefusedMailContinuesFromTheSameRecipient() {
    Command command =
        accept(
            onboarding(ID, WorkflowType.CONTRACT_REGISTRATION, OnboardingStatus.REQUEST),
            CommandEvent.REQUEST_SUBMITTED);
    when(onboardingService.sendMailRegistrationForUser(any()))
        .thenReturn(true)
        .thenThrow(new GenericOnboardingException("refused"))
        .thenReturn(true);

    runAll();

    // The first user once, the second twice.
    verify(onboardingService, times(3)).sendMailRegistrationForUser(any());
    verify(onboardingService, times(1)).createContract(any());
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    assertEquals(
        List.of("user-1:MANAGER", "user-2:MANAGER"),
        step(command, StepCode.NOTIFY_USERS)
            .get("progress", Document.class)
            .getList("sent", String.class));
  }

  @Test
  void run_continuesAfterAnOptionalStepThatFails() {
    Command command =
        accept(
            onboarding(ID, WorkflowType.FOR_APPROVE_GPU, OnboardingStatus.REQUEST),
            CommandEvent.REQUEST_SUBMITTED);
    when(productService.getValidProduct(PRODUCT))
        .thenThrow(new GenericOnboardingException("not available"));

    runAll();

    verify(onboardingService).sendMailOnboardingApprove(any());
    assertEquals("TOBEVALIDATED", storedOnboarding(ID).getString("status"));
    assertEquals("FAILED", step(command, StepCode.BUILD_ATTACHMENTS).getString("status"));
  }

  @Test
  void run_skipsTheStepsWhoseConditionIsFalse() {
    Onboarding onboarding =
        onboarding(ID, WorkflowType.CONFIRMATION, OnboardingStatus.REQUEST);
    onboarding.getInstitution().setInstitutionType(InstitutionType.PG);
    Command command = accept(onboarding, CommandEvent.REQUEST_SUBMITTED);

    runAll();

    Mockito.verifyNoInteractions(onboardingService);
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    assertEquals("SKIPPED", step(command, StepCode.BUILD_CONTRACT).getString("status"));
  }

  @ParameterizedTest
  @CsvSource({
    "PENDING, 1, PENDING, MORE_SIGNATURES_REQUIRED, 0",
    "PENDING, 2, PENDING_IN_REVIEW, MANAGING_INSTITUTION_NEXT, 0",
    "PENDING_IN_REVIEW, 3, COMPLETED, ALL_SIGNATURES_COLLECTED, 1"
  })
  void run_followsTheSignaturesOfTheDocument(
      OnboardingStatus from, int signingStep, String to, String outcome, int completions) {
    Command command =
        accept(
            onboarding(ID, WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE, from),
            CommandEvent.SIGNATURE_RECORDED);
    DocumentResponse document = new DocumentResponse();
    document.setSigningStep(signingStep);
    document.setProductId(PRODUCT);
    when(documentService.getDocumentByOnboardingId(ID)).thenReturn(document);
    ManagingInstitution managingInstitution = new ManagingInstitution();
    managingInstitution.setInstitutionId("managing");
    managingInstitution.setSigningStep(3);
    SigningConfiguration signing = new SigningConfiguration();
    signing.setRequiredSignatures(3);
    ProductResponse product = new ProductResponse();
    product.setManagingInstitutions(List.of(managingInstitution));
    product.setSigningConfiguration(signing);
    when(productService.getValidProduct(PRODUCT)).thenReturn(product);
    when(completionService.createInstitutionAndPersistInstitutionId(any()))
        .thenReturn("institution");

    runAll();

    assertEquals(to, storedOnboarding(ID).getString("status"));
    Document transition = storedExecution(command).get("transition", Document.class);
    assertEquals(outcome, transition.getString("outcome"));
    assertEquals(
        signingStep,
        transition.get("signingInputs", Document.class).getInteger("signingStep").intValue());
    verify(completionService, times(completions)).sendCompletedEmail(any());
    verify(userService, times("PENDING_IN_REVIEW".equals(to) ? 1 : 0))
        .findEmailByInstitutionAndProducts("managing", List.of(PRODUCT));
  }

  @Test
  void run_givesTheInstitutionToTheNextStepsAlsoWhenItIsNotReadableYet() {
    accept(
        onboarding(ID, WorkflowType.CONFIRMATION, OnboardingStatus.PENDING),
        CommandEvent.PROCESSING_REQUESTED);
    when(completionService.createInstitutionAndPersistInstitutionId(any()))
        .thenReturn("institution");

    runAll();

    verify(completionService)
        .persistUsers(
            Mockito.argThat(
                onboarding -> "institution".equals(onboarding.getInstitution().getId())));
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
  }

  @Test
  void run_rejectionSendsTheMailAndClosesTheEarlierIncident() {
    Command failed = accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .when(completionService)
        .persistUsers(any());
    runAll();
    Command rejection = recordRejection("wrong data");

    runAll();

    verify(completionService).sendMailRejection(any());
    Document onboarding = storedOnboarding(ID);
    assertEquals("REJECTED", onboarding.getString("status"));
    assertEquals("SUCCEEDED", storedExecution(rejection).getString("status"));
    assertEquals("SUPERSEDED", storedExecution(failed).getString("status"));
    assertEquals("ONBOARDING_REJECTED", storedExecution(failed).getString("closeReason"));
  }

  @Test
  void run_doesNotSendAMailWhenTheUserRejected() {
    accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    Command rejection = recordRejection("REJECTED_BY_USER");

    runAll();

    Mockito.verifyNoInteractions(completionService);
    assertEquals("SUCCEEDED", storedExecution(rejection).getString("status"));
  }

  @Test
  void run_aFailedRejectionMailDoesNotReopenTheOnboarding() {
    accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    Command rejection = recordRejection("wrong data");
    doThrow(new GenericOnboardingException("refused"))
        .when(completionService)
        .sendMailRejection(any());

    runAll();

    assertEquals("REJECTED", storedOnboarding(ID).getString("status"));
    assertIncident(rejection, IncidentCause.RETRIES_EXHAUSTED, "SEND_REJECTION_MAIL");
  }

  @Test
  void run_usesTheDefinitionPinnedOnTheOnboarding() {
    when(definitionApi.getWorkflowDefinition("users-pg", 1))
        .thenReturn(
            WorkflowDefinitionJson.write(
                BundledDefinitions.load(TENANT, WorkflowFamily.USERS_PG)));
    Command command = acceptDeclarative("users-pg", 1);

    runAll();

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertEquals("DECLARATIVE", storedExecution(command).getString("planSource"));
    assertEquals("users-pg", storedExecution(command).getString("definitionId"));
  }

  @Test
  void run_refusesADefinitionOfAnotherTenant() {
    when(definitionApi.getWorkflowDefinition(anyString(), Mockito.anyInt()))
        .thenReturn(
            WorkflowDefinitionJson.write(BundledDefinitions.load("AR", WorkflowFamily.USERS_PG)));
    Command command = acceptDeclarative("users-pg", 1);

    runAll();

    Mockito.verifyNoInteractions(completionService);
    assertIncident(command, IncidentCause.PERMANENT_FAILURE, "TRANSITION_SELECTION");
  }

  @Test
  void claim_doesNotSeeTheExecutionsOfAnotherTenant() {
    accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);

    assertTrue(
        inTenant("AR", () -> executions.claim("worker", Instant.now(), LEASE)).isEmpty());
    assertTrue(claim().isPresent());
  }

  @Test
  void run_worksInTheTenantOfTheExecution() {
    accept(usersPg(), CommandEvent.PROCESSING_REQUESTED);
    doAnswer(
            invocation -> {
              assertEquals(TENANT, TenantContext.requiredTenant());
              return null;
            })
        .when(completionService)
        .persistUsers(any());
    Execution claimed = claim().orElseThrow();

    inTenant(
        "AR",
        () -> {
          runner.run(claimed, () -> false);
          return null;
        });

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
  }

  private static Onboarding usersPg() {
    return onboarding(ID, WorkflowType.USERS_PG, OnboardingStatus.PENDING);
  }

  private static Onboarding forApprove() {
    return onboarding(ID, WorkflowType.FOR_APPROVE, OnboardingStatus.REQUEST);
  }

  private Command acceptDeclarative(String definitionId, int version) {
    return accept(
        usersPg(),
        new PinnedPlan("DECLARATIVE", definitionId, version),
        CommandEvent.PROCESSING_REQUESTED);
  }

  /** Same changes that onboarding-ms makes for the decision of an operator. */
  private void resumeAsOperator(Bson decision) {
    String recordedStatus =
        storedOnboarding(ID).get("pendingCommand", Document.class).getString("recordedStatus");
    collections
        .onboardings()
        .updateOne(
            Filters.eq("_id", ID),
            Updates.combine(
                Updates.set("status", recordedStatus),
                Updates.set("pendingCommand.recordedAt", Instant.now().plusMillis(1))));
    collections
        .executions()
        .updateOne(
            Filters.eq("onboardingId", ID),
            Updates.combine(
                Updates.set("status", "READY"),
                Updates.set("nextAttemptAt", Instant.now()),
                Updates.set("attempts", 0),
                Updates.set("leaseExpiries", 0),
                Updates.unset("startedAt"),
                Updates.unset("mismatchSince"),
                Updates.unset("incident"),
                decision));
  }

  /** Same result of the rejection in onboarding-ms, that writes everything at once. */
  private Command recordRejection(String reason) {
    collections
        .onboardings()
        .updateOne(
            Filters.eq("_id", ID),
            Updates.combine(
                Updates.set("status", "REJECTED"),
                Updates.set("reasonForReject", reason),
                Updates.inc("revision", 1L)));
    return acceptNext(
        WorkflowIds.commandId(ID, CommandEvent.REJECTION_RECORDED),
        CommandEvent.REJECTION_RECORDED);
  }

  private Document step(Command command, StepCode code) {
    return storedExecution(command)
        .get("steps", Document.class)
        .get(code.name(), Document.class);
  }

  private Document incident(Command command) {
    return storedExecution(command).get("incident", Document.class);
  }

  private void assertIncident(Command command, IncidentCause cause, String step) {
    assertEquals("NEEDS_REVIEW", storedExecution(command).getString("status"));
    Document incident = incident(command);
    assertNotNull(incident);
    assertEquals(cause.name(), incident.getString("cause"));
    assertEquals(step, incident.getString("step"));
    assertNull(incident.get("failurePending"));
    assertTrue(claim().isEmpty());
  }
}
