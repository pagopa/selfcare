package it.pagopa.selfcare.onboarding.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.controller.request.ApproveRequest;
import it.pagopa.selfcare.onboarding.controller.request.ReasonRequest;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.model.FormItem;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.helper.WorkflowCommandHelper;
import it.pagopa.selfcare.onboarding.service.impl.OnboardingServiceDefault;
import it.pagopa.selfcare.onboarding.support.TenantMongoTestResource;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.io.File;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.onboarding_functions_json.model.OrchestrationResponse;
import org.openapi.quarkus.product_json.model.Features;
import org.openapi.quarkus.product_json.model.OriginEntry;
import org.openapi.quarkus.product_json.model.ProductResponse;

@QuarkusTest
@QuarkusTestResource(value = TenantMongoTestResource.class, restrictToAnnotatedClass = true)
class WorkflowCommandMongoTest {

  private static final String DATABASE = "dummyOnboarding";
  private static final String PRODUCT = "prod-io";
  private static final String OPERATOR = "operator";

  @Inject OnboardingServiceDefault service;
  @Inject WorkflowCommandHelper commandHelper;
  @Inject OnboardingRepository repository;
  @Inject ReactiveMongoClient mongoClient;

  @InjectMock TenantContext tenantContext;
  @InjectMock ProductService productService;
  @InjectMock DocumentService documentService;
  @InjectMock OrchestrationService orchestrationService;

  @BeforeEach
  void setUp() {
    when(tenantContext.requiredTenantId()).thenReturn("AR");
    when(tenantContext.getTenantId()).thenReturn("AR");
    when(tenantContext.isInitialized()).thenReturn(true);
    when(productService.getValidProduct(anyString(), nullable(String.class)))
        .thenReturn(Uni.createFrom().item(product()));
    when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
        .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));
    onboardings().deleteMany(new Document()).await().indefinitely();
    executions().deleteMany(new Document()).await().indefinitely();
  }

  // Approval

  @Test
  void approvalAndItsCommandAreSavedAndEnqueued() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));

    approve(onboarding);

    Document stored = stored(onboarding);
    assertEquals(OPERATOR, stored.getString("processedByUserUid"));
    assertEquals("TOBEVALIDATED", stored.getString("status"));
    assertEquals(0L, stored.getLong("revision"));
    assertEquals("APPROVAL_RECORDED", command(stored).getString("event"));
    assertEquals("READY", command(stored).getString("state"));
    Document execution = onlyExecution();
    assertEquals(command(stored).getString("commandId"), execution.getString("commandId"));
    assertEquals(onboarding.getId(), execution.getString("onboardingId"));
    assertEquals("AR", execution.getString("tenantId"));
    assertEquals("READY", execution.getString("status"));
    verifyNoInteractions(orchestrationService);
  }

  @Test
  void repeatedAndConcurrentApprovalsAreAcceptedOnce() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));

    Uni.combine()
        .all()
        .unis(
            service.approve(onboarding.getId(), approval()),
            service.approve(onboarding.getId(), approval()))
        .asTuple()
        .await()
        .indefinitely();
    approve(onboarding);

    onlyExecution();
  }

  @Test
  void approvalEnqueuesACommandLostBeforeItsExecutionWasCreated() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));
    approve(onboarding);
    executions().deleteMany(new Document()).await().indefinitely();

    approve(onboarding);

    assertEquals("APPROVAL_RECORDED", onlyExecution().getString("event"));
  }

  @Test
  void approvalIsRefusedWhileAnotherCommandIsPending() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));
    setPending(onboarding, "another-command", "REQUEST_SUBMITTED", "READY", Instant.now());

    assertThrows(ResourceConflictException.class, () -> approve(onboarding));

    assertNull(stored(onboarding).getString("processedByUserUid"));
    assertEquals(0, countExecutions());
  }

  @Test
  void approvalWithoutTheOperatorIsRefused() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));
    var approval = service.approve(onboarding.getId(), new ApproveRequest()).await();

    assertThrows(InvalidRequestException.class, approval::indefinitely);
    assertNull(stored(onboarding).get("pendingCommand"));
  }

  @Test
  void acceptingACommandClosesTheExecutionAlreadyApplied() {
    Onboarding onboarding = onWorker(OnboardingStatus.TOBEVALIDATED);
    onboarding.setLastAppliedCommandId("applied");
    save(onboarding);
    String executionId = WorkflowIds.executionId("AR", onboarding.getId(), "applied");
    executions()
        .insertOne(
            new Document("_id", executionId).append("tenantId", "AR").append("status", "COMMITTING"))
        .await()
        .indefinitely();

    approve(onboarding);

    assertEquals(
        "SUCCEEDED",
        executions().find(Filters.eq("_id", executionId)).toUni().await().indefinitely()
            .getString("status"));
  }

  // Rejection

  @Test
  void rejectionReplacesThePendingCommand() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.TOBEVALIDATED));
    approve(onboarding);

    assertEquals(1L, reject(onboarding));

    Document stored = stored(onboarding);
    assertEquals("REJECTED", stored.getString("status"));
    assertEquals("wrong data", stored.getString("reasonForReject"));
    assertEquals(1L, stored.getLong("revision"));
    assertEquals("REJECTION_RECORDED", command(stored).getString("event"));
    assertEquals(1L, command(stored).getLong("expectedRevision"));
    assertEquals(2, countExecutions());
    verifyNoInteractions(orchestrationService);
  }

  @Test
  void repeatedRejectionHasNoFurtherEffect() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    reject(onboarding);
    Document rejected = stored(onboarding);

    assertEquals(1L, reject(onboarding));

    assertEquals(rejected, stored(onboarding));
    onlyExecution();
  }

  @Test
  void rejectionIsAppliedToTheStatusReachedInTheMeantime() {
    Onboarding stale = save(onWorker(OnboardingStatus.TOBEVALIDATED));
    advance(stale, "PENDING");

    commandHelper.recordRejection(stale, reason()).await().indefinitely();

    assertEquals("REJECTED", stored(stale).getString("status"));
    assertEquals(2L, stored(stale).getLong("revision"));
    assertEquals(OnboardingStatus.REJECTED, stale.getStatus());
    assertEquals("REJECTION_RECORDED", stale.getPendingCommand().getEvent());
  }

  @Test
  void rejectionIsRefusedWhenTheOnboardingCompletedInTheMeantime() {
    Onboarding stale = save(onWorker(OnboardingStatus.PENDING));
    advance(stale, "COMPLETED");
    var rejection = commandHelper.recordRejection(stale, reason()).await();

    assertThrows(InvalidRequestException.class, rejection::indefinitely);
    assertEquals("COMPLETED", stored(stale).getString("status"));
  }

  @Test
  void deletedOnboardingCannotBeRejected() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.DELETED));

    assertThrows(InvalidRequestException.class, () -> reject(onboarding));
  }

  // Documents

  @Test
  void onboardingWithItsDocumentsIsSubmittedOnce() {
    Onboarding first = save(onWorker(OnboardingStatus.REQUESTING));
    Onboarding second = repository.findById(first.getId()).await().indefinitely();

    commandHelper.recordSubmission(first).await().indefinitely();
    commandHelper.recordSubmission(second).await().indefinitely();

    Document stored = stored(first);
    assertEquals("REQUEST", stored.getString("status"));
    assertEquals(1L, stored.getLong("revision"));
    assertEquals("REQUEST_SUBMITTED", command(stored).getString("event"));
  }

  // Signature

  @Test
  void signatureIsUploadedThenRecorded() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    documentHasSignatures(0);
    uploadReturns(200);

    complete(onboarding);

    assertEquals(
        WorkflowIds.signatureCommandId(onboarding.getId(), 1),
        command(stored(onboarding)).getString("commandId"));
    assertEquals("READY", command(stored(onboarding)).getString("state"));
    assertEquals("SIGNATURE_RECORDED", onlyExecution().getString("event"));
  }

  @Test
  void signatureStoredBeforeACrashIsRecordedWithoutAnotherUpload() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    prepareSignature(onboarding, Instant.now());
    documentHasSignatures(1);

    complete(onboarding);

    assertEquals("READY", command(stored(onboarding)).getString("state"));
    onlyExecution();
    verify(documentService, never()).uploadSignedContract(any(), any());
  }

  @Test
  void signatureIsRefusedWhileAnotherUploadIsInProgress() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    prepareSignature(onboarding, Instant.now());
    documentHasSignatures(0);

    assertThrows(ResourceConflictException.class, () -> complete(onboarding));

    verify(documentService, never()).uploadSignedContract(any(), any());
    assertEquals(0, countExecutions());
  }

  @Test
  void abandonedUploadCanBeTakenOver() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    prepareSignature(onboarding, Instant.now().minus(Duration.ofMinutes(5)));
    documentHasSignatures(0);
    uploadReturns(200);

    complete(onboarding);

    assertEquals("READY", command(stored(onboarding)).getString("state"));
    onlyExecution();
  }

  @Test
  void signatureSentTwiceIsNotUploadedAgain() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    documentHasSignatures(0);
    uploadReturns(200);
    complete(onboarding);
    documentHasSignatures(1);

    assertThrows(ResourceConflictException.class, () -> complete(onboarding));

    verify(documentService, times(1)).uploadSignedContract(any(), any());
    onlyExecution();
  }

  @Test
  void refusedDocumentReleasesTheSignature() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    documentHasSignatures(0);
    uploadReturns(400);

    assertThrows(WebApplicationException.class, () -> complete(onboarding));

    assertFalse(stored(onboarding).containsKey("pendingCommand"));
    assertEquals(0, countExecutions());
  }

  @Test
  void uploadWithAnUnknownOutcomeKeepsTheReservation() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.PENDING));
    documentHasSignatures(0);
    uploadReturns(500);

    assertThrows(WebApplicationException.class, () -> complete(onboarding));

    assertEquals("PREPARING", command(stored(onboarding)).getString("state"));
    assertEquals(0, countExecutions());
  }

  // Deletion

  @Test
  void deletionInvalidatesTheTransitionInProgress() {
    Onboarding onboarding = save(onWorker(OnboardingStatus.COMPLETED));
    setPending(onboarding, "in-progress", "SIGNATURE_RECORDED", "READY", Instant.now());
    when(orchestrationService.triggerOrchestrationDeleteInstitutionAndUser(any()))
        .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

    service.deleteOnboarding(onboarding.getId()).await().indefinitely();

    Document stored = stored(onboarding);
    assertEquals("DELETED", stored.getString("status"));
    assertEquals(1L, stored.getLong("revision"));
    assertFalse(stored.containsKey("pendingCommand"));
  }

  // Durable Functions

  @Test
  void onboardingWithoutAnEngineStaysOnDurable() {
    Onboarding onboarding = save(onboarding(OnboardingStatus.TOBEVALIDATED));

    approve(onboarding);
    reject(onboarding);

    Document stored = stored(onboarding);
    assertEquals("REJECTED", stored.getString("status"));
    assertFalse(
        Stream.of("engine", "revision", "pendingCommand", "definitionId")
            .anyMatch(stored::containsKey));
    assertEquals(0, countExecutions());
    verify(orchestrationService).triggerOrchestrationIfEnabled(onboarding.getId(), null);
    verify(orchestrationService).triggerOrchestrationIfEnabled(onboarding.getId(), "60");
  }

  @Test
  void onboardingWithAnUnknownEngineIsNotStarted() {
    Onboarding onboarding = onboarding(OnboardingStatus.TOBEVALIDATED);
    onboarding.setEngine("FUTURE");
    save(onboarding);

    assertThrows(IllegalArgumentException.class, () -> approve(onboarding));

    verifyNoInteractions(orchestrationService);
    assertEquals(0, countExecutions());
  }

  // Helpers

  private void approve(Onboarding onboarding) {
    service.approve(onboarding.getId(), approval()).await().indefinitely();
  }

  private Long reject(Onboarding onboarding) {
    return service.rejectOnboarding(onboarding.getId(), reason()).await().indefinitely();
  }

  private void complete(Onboarding onboarding) {
    service
        .complete(
            onboarding.getId(),
            FormItem.builder().file(new File("contract.pdf.p7m")).fileName("contract").build())
        .await()
        .indefinitely();
  }

  private static ApproveRequest approval() {
    ApproveRequest request = new ApproveRequest();
    request.setUserUid(OPERATOR);
    return request;
  }

  private static ReasonRequest reason() {
    ReasonRequest request = new ReasonRequest();
    request.setReasonForReject("wrong data");
    return request;
  }

  private void documentHasSignatures(int signatures) {
    when(documentService.getDocumentByOnboardingId(any()))
        .thenReturn(
            Uni.createFrom().item(DocumentResponse.builder().signingStep(signatures).build()));
  }

  private void uploadReturns(int status) {
    when(documentService.uploadSignedContract(
            argThat(request -> request.signingStep == 1), anyString()))
        .thenReturn(Uni.createFrom().item(() -> Response.status(status).build()));
  }

  private void prepareSignature(Onboarding onboarding, Instant recordedAt) {
    setPending(
        onboarding,
        WorkflowIds.signatureCommandId(onboarding.getId(), 1),
        CommandEvent.SIGNATURE_RECORDED.name(),
        "PREPARING",
        recordedAt);
  }

  private void setPending(
      Onboarding onboarding, String commandId, String event, String state, Instant recordedAt) {
    Document command =
        new Document("schemaVersion", 1)
            .append("commandId", commandId)
            .append("event", event)
            .append("state", state)
            .append("expectedRevision", 0L)
            .append("recordedStatus", onboarding.getStatus().name())
            .append("correlationId", "correlation")
            .append("recordedAt", Date.from(recordedAt));
    onboardings()
        .updateOne(
            Filters.eq("_id", onboarding.getId()),
            new Document("$set", new Document("pendingCommand", command)))
        .await()
        .indefinitely();
  }

  /** A transition applied by the worker after the onboarding was read. */
  private void advance(Onboarding onboarding, String status) {
    onboardings()
        .updateOne(
            Filters.eq("_id", onboarding.getId()),
            new Document("$set", new Document("status", status))
                .append("$inc", new Document("revision", 1L)))
        .await()
        .indefinitely();
  }

  private Onboarding save(Onboarding onboarding) {
    return repository.persist(onboarding).await().indefinitely();
  }

  private Document stored(Onboarding onboarding) {
    return onboardings()
        .find(Filters.eq("_id", onboarding.getId()))
        .toUni()
        .await()
        .indefinitely();
  }

  private static Document command(Document onboarding) {
    return onboarding.get("pendingCommand", Document.class);
  }

  private Document onlyExecution() {
    assertEquals(1, countExecutions());
    return executions().find().toUni().await().indefinitely();
  }

  private long countExecutions() {
    return executions().countDocuments().await().indefinitely();
  }

  private ReactiveMongoCollection<Document> onboardings() {
    return mongoClient.getDatabase(DATABASE).getCollection("onboardings");
  }

  private ReactiveMongoCollection<Document> executions() {
    return mongoClient.getDatabase(DATABASE).getCollection("workflowExecutions");
  }

  private static Onboarding onWorker(OnboardingStatus status) {
    Onboarding onboarding = onboarding(status);
    onboarding.setEngine("WORKER");
    onboarding.setPlanSource("JAVA");
    onboarding.setDefinitionId("for-approve");
    onboarding.setDefinitionVersion(1);
    onboarding.setRevision(0L);
    return onboarding;
  }

  private static Onboarding onboarding(OnboardingStatus status) {
    Institution institution = new Institution();
    institution.setInstitutionType(InstitutionType.PA);
    institution.setOrigin(Origin.IPA);
    institution.setOriginId("origin-id");
    institution.setTaxCode("12345678901");
    Onboarding onboarding = new Onboarding();
    onboarding.setId(UUID.randomUUID().toString());
    onboarding.setProductId(PRODUCT);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
    onboarding.setStatus(status);
    onboarding.setInstitution(institution);
    onboarding.setUsers(List.of());
    onboarding.setCreatedAt(LocalDateTime.now());
    onboarding.setExpiringDate(LocalDateTime.now().plusDays(30));
    return onboarding;
  }

  private static ProductResponse product() {
    return new ProductResponse()
        .productId(PRODUCT)
        .tenantId("AR")
        .title("title")
        .features(new Features().enabled(true))
        .institutionOrigins(
            List.of(
                new OriginEntry()
                    .institutionType(org.openapi.quarkus.product_json.model.InstitutionType.PA)
                    .origin(org.openapi.quarkus.product_json.model.Origin.IPA)));
  }
}
