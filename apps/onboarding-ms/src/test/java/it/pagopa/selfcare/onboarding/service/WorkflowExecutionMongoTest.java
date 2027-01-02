package it.pagopa.selfcare.onboarding.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionsResponse;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService.OperatorDecision;
import it.pagopa.selfcare.onboarding.support.TenantMongoTestResource;
import it.pagopa.selfcare.tenant.TenantContext;
import jakarta.inject.Inject;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The documents are the ones that onboarding-worker leaves when it opens an incident. */
@QuarkusTest
@QuarkusTestResource(value = TenantMongoTestResource.class, restrictToAnnotatedClass = true)
class WorkflowExecutionMongoTest {

  private static final String DATABASE = "dummyOnboarding";
  private static final String ID = "onboarding-1";
  private static final String COMMAND = ID + "-signature-1";
  private static final Instant RECORDED_AT =
      Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.MILLIS);
  private static final OperatorDecision DECISION =
      new OperatorDecision("operator", "service restored");

  @Inject WorkflowExecutionService service;
  @Inject ReactiveMongoClient mongoClient;
  @InjectMock TenantContext tenantContext;

  @BeforeEach
  void setUp() {
    when(tenantContext.requiredTenantId()).thenReturn("AR");
    when(tenantContext.getTenantId()).thenReturn("AR");
    when(tenantContext.isInitialized()).thenReturn(true);
    onboardings().deleteMany(new Document()).await().indefinitely();
    executions().deleteMany(new Document()).await().indefinitely();
  }

  // Resume

  @Test
  void resumeStartsAgainFromTheFailedStep() {
    store(onboarding("FAILED", "PENDING"));
    storeExecution(failedOnUsers());

    resume();

    Document onboarding = onboarding();
    assertEquals("PENDING", onboarding.getString("status"));
    assertEquals(0L, onboarding.getLong("revision"));
    Document command = onboarding.get("pendingCommand", Document.class);
    assertEquals(COMMAND, command.getString("commandId"));
    // A write that the worker decided before the operator no longer matches this command.
    assertTrue(command.getDate("recordedAt").toInstant().isAfter(RECORDED_AT));
    Document execution = execution();
    assertEquals("READY", execution.getString("status"));
    assertFalse(execution.getDate("nextAttemptAt").toInstant().isAfter(Instant.now()));
    assertEquals(0, execution.getInteger("attempts"));
    assertEquals(0, execution.getInteger("leaseExpiries"));
    assertFalse(execution.containsKey("incident"));
    assertFalse(execution.containsKey("startedAt"));
    assertEquals(true, execution.getBoolean("activatedAtPresent"));
    assertEquals(
        "SUCCEEDED",
        execution
            .get("steps", Document.class)
            .get("CREATE_INSTITUTION", Document.class)
            .getString("status"));
    assertEquals(1, execution.getList("history", Document.class).size());
    Document action = execution.getList("operatorActions", Document.class).get(0);
    assertEquals("RESUME", action.getString("action"));
    assertEquals("operator", action.getString("operatorId"));
    assertEquals("service restored", action.getString("reason"));
    assertEquals(
        "RETRIES_EXHAUSTED", action.get("incident", Document.class).getString("cause"));
  }

  @Test
  void resumeSendsAgainAnEmailWithAnUnknownOutcome() {
    store(onboarding("PENDING", "PENDING"));
    storeExecution(uncertainMail());

    resume();

    assertEquals("PENDING", onboarding().getString("status"));
    assertEquals("READY", execution().getString("status"));
    Document progress = progress();
    assertFalse(progress.containsKey("sending"));
    assertEquals(List.of("user-1:MANAGER"), progress.getList("sent", String.class));
  }

  @Test
  void resumeCompletesADecisionInterruptedHalfway() {
    Document resumed = resumedHalfway();
    store(resumed);
    storeExecution(failedOnUsers());

    resume();

    assertEquals("READY", execution().getString("status"));
    // The worker may already be running the command: another write would refuse its result.
    assertEquals(resumed, onboarding());
  }

  @ParameterizedTest
  @CsvSource({
    // The onboarding was rejected: this command will never be applied.
    "pendingCommand.commandId, another-command",
    // The contract of an import was never stored.
    "pendingCommand.state, PREPARING",
    "engine, DURABLE",
    "engine, UNKNOWN",
    "status, REJECTED"
  })
  void resumeIsRefusedWhenTheCommandCannotContinue(String field, String value) {
    store(onboarding("FAILED", "PENDING"));
    storeExecution(failedOnUsers());
    onboardings()
        .updateOne(Filters.eq("_id", ID), Updates.set(field, value))
        .await()
        .indefinitely();
    Document before = onboarding();

    assertThrows(ResourceConflictException.class, this::resume);

    assertEquals(before, onboarding());
    assertEquals("NEEDS_REVIEW", execution().getString("status"));
  }

  @Test
  void onlyOneOfTwoOperatorsDecides() {
    store(onboarding("FAILED", "PENDING"));
    storeExecution(failedOnUsers());

    List<Boolean> outcomes =
        Uni.join()
            .all(
                Stream.of(service.resume(ID, COMMAND, DECISION), service.close(ID, COMMAND, DECISION))
                    .map(
                        decision ->
                            decision
                                .replaceWith(true)
                                .onFailure(ResourceConflictException.class)
                                .recoverWithItem(false))
                    .toList())
            .andCollectFailures()
            .await()
            .indefinitely();

    assertEquals(1, outcomes.stream().filter(applied -> applied).count());
    assertEquals(1, execution().getList("operatorActions", Document.class).size());
    boolean resumed = "READY".equals(execution().getString("status"));
    assertEquals(resumed ? "PENDING" : "FAILED", onboarding().getString("status"));
    assertEquals(resumed, onboarding().containsKey("pendingCommand"));
  }

  @Test
  void decisionsNeedAnOpenIncidentOfTheTenant() {
    store(onboarding("PENDING", "PENDING"));
    assertThrows(ResourceNotFoundException.class, this::resume);
    storeExecution(failedOnUsers().append("status", "RUNNING"));
    assertThrows(ResourceConflictException.class, this::resume);
    executions().deleteMany(new Document()).await().indefinitely();
    storeExecution(failedOnUsers());
    when(tenantContext.requiredTenantId()).thenReturn("PNPG");

    assertThrows(ResourceNotFoundException.class, this::resume);
  }

  // Confirm

  @Test
  void confirmedEmailIsNotSentAgain() {
    store(onboarding("PENDING", "PENDING"));
    storeExecution(uncertainMail());

    service.confirmEffect(ID, COMMAND, DECISION).await().indefinitely();

    assertEquals("READY", execution().getString("status"));
    Document progress = progress();
    assertFalse(progress.containsKey("sending"));
    assertEquals(
        List.of("user-1:MANAGER", "user-2:DELEGATE"), progress.getList("sent", String.class));
    assertEquals(
        "CONFIRM_EFFECT",
        execution().getList("operatorActions", Document.class).get(0).getString("action"));
  }

  @Test
  void confirmIsRefusedWithoutAnUncertainEffect() {
    store(onboarding("FAILED", "PENDING"));
    storeExecution(failedOnUsers());
    Uni<Void> confirmation = service.confirmEffect(ID, COMMAND, DECISION);

    assertThrows(
        ResourceConflictException.class, () -> confirmation.await().indefinitely());

    assertEquals("NEEDS_REVIEW", execution().getString("status"));
    assertEquals("FAILED", onboarding().getString("status"));
  }

  // Close

  @ParameterizedTest
  @CsvSource({"FAILED", "PENDING"})
  void closeGivesUpOnTheCommand(String status) {
    store(onboarding(status, "PENDING"));
    storeExecution(failedOnUsers());

    close();

    Document onboarding = onboarding();
    assertEquals("FAILED", onboarding.getString("status"));
    assertEquals(1L, onboarding.getLong("revision"));
    assertFalse(onboarding.containsKey("pendingCommand"));
    assertEquals("must stay", onboarding.getString("unknownField"));
    Document execution = execution();
    assertEquals("SUPERSEDED", execution.getString("status"));
    assertEquals("CLOSED_BY_OPERATOR", execution.getString("closeReason"));
    assertNotNull(execution.getDate("closedAt"));
    assertEquals(
        "RETRIES_EXHAUSTED", execution.get("incident", Document.class).getString("cause"));
  }

  @Test
  void closeDoesNotUndoADecisionToResume() {
    Document resumed = resumedHalfway();
    store(resumed);
    storeExecution(failedOnUsers());

    assertThrows(ResourceConflictException.class, this::close);

    assertEquals(resumed, onboarding());
    assertEquals("NEEDS_REVIEW", execution().getString("status"));
  }

  @Test
  void closeDoesNotTouchAnOnboardingThatHasEnded() {
    store(onboarding("REJECTED", "REJECTED"));
    storeExecution(uncertainMail());
    Document before = onboarding();

    close();

    assertEquals(before, onboarding());
    assertEquals("SUPERSEDED", execution().getString("status"));
  }

  @Test
  void closeAlsoWorksWhenTheOnboardingBelongsToAnotherCommand() {
    Document onboarding = onboarding("PENDING", "PENDING");
    onboarding.get("pendingCommand", Document.class).append("commandId", "another-command");
    store(onboarding);
    storeExecution(failedOnUsers());

    close();

    assertEquals(onboarding, onboarding());
    assertEquals("SUPERSEDED", execution().getString("status"));
  }

  // Read

  @Test
  void openIncidentsOfTheTenantAreListed() {
    storeExecution(uncertainMail());
    storeExecution(
        failedOnUsers()
            .append("_id", "AR:onboarding-2:command")
            .append("onboardingId", "onboarding-2")
            .append("createdAt", new Date()));
    storeExecution(failedOnUsers().append("_id", "PNPG:other").append("tenantId", "PNPG"));
    storeExecution(failedOnUsers().append("_id", "AR:running").append("status", "RUNNING"));
    storeExecution(new Document("_id", "AR:recovery-scan").append("tenantId", "AR"));

    WorkflowExecutionsResponse incidents = find(null, 0, 1);

    assertEquals(2L, incidents.getCount());
    assertEquals(1, incidents.getItems().size());
    WorkflowExecutionResponse oldest = incidents.getItems().get(0);
    assertEquals(ID, oldest.getOnboardingId());
    assertEquals("UNCERTAIN_EFFECT", oldest.getIncident().getCause());
    assertEquals("user-2:DELEGATE", oldest.getIncident().getUncertainRecipient());
    assertEquals("onboarding-2", find(null, 1, 1).getItems().get(0).getOnboardingId());
  }

  @Test
  void executionsOfAnOnboardingShowTheirHistoryWithoutOutputs() {
    store(onboarding("FAILED", "PENDING"));
    storeExecution(failedOnUsers());
    close();

    WorkflowExecutionResponse execution = find(ID, 0, 20).getItems().get(0);

    assertEquals("SUPERSEDED", execution.getStatus());
    assertEquals("PENDING", execution.getFromStatus());
    assertEquals("COMPLETED", execution.getToStatus());
    assertEquals(
        List.of("CREATE_INSTITUTION:SUCCEEDED", "CREATE_USERS:PENDING"),
        execution.getSteps().stream()
            .map(step -> step.getStep() + ":" + step.getStatus())
            .toList());
    assertEquals("FAILED", execution.getAttempts().get(0).getOutcome());
    assertEquals("CLOSE", execution.getOperatorActions().get(0).getAction());
    assertEquals(
        "CREATE_USERS", execution.getOperatorActions().get(0).getIncident().getStep());
    assertNull(execution.getIncident().getUncertainRecipient());
    assertFalse(execution.toString().contains("institution-1"));
  }

  private void resume() {
    service.resume(ID, COMMAND, DECISION).await().indefinitely();
  }

  private void close() {
    service.close(ID, COMMAND, DECISION).await().indefinitely();
  }

  private WorkflowExecutionsResponse find(String onboardingId, int page, int size) {
    return service.findExecutions(onboardingId, page, size).await().indefinitely();
  }

  private static Document onboarding(String status, String recordedStatus) {
    return new Document("_id", ID)
        .append("tenantId", "AR")
        .append("productId", "prod-io")
        .append("workflowType", "CONTRACT_REGISTRATION")
        .append("status", status)
        .append("engine", "WORKER")
        .append("revision", 0L)
        .append("unknownField", "must stay")
        .append(
            "pendingCommand",
            new Document("schemaVersion", 1)
                .append("commandId", COMMAND)
                .append("event", "SIGNATURE_RECORDED")
                .append("state", "READY")
                .append("expectedRevision", 0L)
                .append("recordedStatus", recordedStatus)
                .append("correlationId", "correlation")
                .append("recordedAt", Date.from(RECORDED_AT)));
  }

  /** The onboarding after the first of the two writes of a decision to resume. */
  private static Document resumedHalfway() {
    Document onboarding = onboarding("PENDING", "PENDING");
    onboarding
        .get("pendingCommand", Document.class)
        .append("recordedAt", Date.from(RECORDED_AT.plusSeconds(300)));
    return onboarding;
  }

  private static Document failedOnUsers() {
    return stopped("RETRIES_EXHAUSTED", "CREATE_USERS")
        .append(
            "steps",
            new Document(
                "CREATE_INSTITUTION",
                new Document("status", "SUCCEEDED")
                    .append("outputs", new Document("institutionId", "institution-1"))));
  }

  private static Document uncertainMail() {
    return stopped("UNCERTAIN_EFFECT", "NOTIFY_USERS")
        .append(
            "steps",
            new Document(
                "NOTIFY_USERS",
                new Document(
                    "progress",
                    new Document("sent", List.of("user-1:MANAGER"))
                        .append("sending", "user-2:DELEGATE"))));
  }

  private static Document stopped(String cause, String step) {
    Date past = Date.from(RECORDED_AT);
    return new Document("_id", "AR:" + ID + ":" + COMMAND)
        .append("tenantId", "AR")
        .append("onboardingId", ID)
        .append("commandId", COMMAND)
        .append("event", "SIGNATURE_RECORDED")
        .append("status", "NEEDS_REVIEW")
        .append("createdAt", past)
        .append("startedAt", past)
        .append("attempts", 4)
        .append("leaseExpiries", 1)
        .append("activatedAtPresent", true)
        .append(
            "transition",
            new Document("index", 1)
                .append("from", "PENDING")
                .append("to", "COMPLETED")
                .append(
                    "steps",
                    List.of(
                        new Document("step", "CREATE_INSTITUTION"),
                        new Document("step", "CREATE_USERS"))))
        .append(
            "history",
            List.of(
                new Document("step", step)
                    .append("attempt", 5)
                    .append("startedAt", past)
                    .append("endedAt", past)
                    .append("outcome", "FAILED")
                    .append("error", "ProcessingException")))
        .append(
            "incident",
            new Document("cause", cause)
                .append("step", step)
                .append("attempts", 5)
                .append("openedAt", past)
                .append("commandRecordedAt", past)
                .append("error", "ProcessingException"));
  }

  private void store(Document onboarding) {
    onboardings().insertOne(onboarding).await().indefinitely();
  }

  private void storeExecution(Document execution) {
    executions().insertOne(execution).await().indefinitely();
  }

  private Document onboarding() {
    return onboardings().find(Filters.eq("_id", ID)).toUni().await().indefinitely();
  }

  private Document execution() {
    return executions().find(Filters.eq("commandId", COMMAND)).toUni().await().indefinitely();
  }

  private Document progress() {
    return execution()
        .get("steps", Document.class)
        .get("NOTIFY_USERS", Document.class)
        .get("progress", Document.class);
  }

  private ReactiveMongoCollection<Document> onboardings() {
    return mongoClient.getDatabase(DATABASE).getCollection("onboardings");
  }

  private ReactiveMongoCollection<Document> executions() {
    return mongoClient.getDatabase(DATABASE).getCollection("workflowExecutions");
  }
}
