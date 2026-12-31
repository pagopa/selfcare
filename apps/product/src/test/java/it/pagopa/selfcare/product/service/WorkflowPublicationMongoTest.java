package it.pagopa.selfcare.product.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mongodb.client.model.Filters;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.product.exception.ConflictException;
import it.pagopa.selfcare.product.exception.InvalidRequestException;
import it.pagopa.selfcare.product.exception.ResourceNotFoundException;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.WorkflowBinding;
import it.pagopa.selfcare.product.model.WorkflowBindingChange;
import it.pagopa.selfcare.product.model.dto.request.WorkflowBindingRequest;
import it.pagopa.selfcare.product.repository.ProductRepository;
import it.pagopa.selfcare.product.repository.WorkflowBindingRepository;
import it.pagopa.selfcare.product.testsupport.TenantMongoTestResource;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import jakarta.inject.Inject;
import java.util.List;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(value = TenantMongoTestResource.class, restrictToAnnotatedClass = true)
class WorkflowPublicationMongoTest {

  private static final String PRODUCT = "prod-workflow";
  private static final String DEFINITION = "for-approve";
  private static final WorkflowFamily TYPE = WorkflowFamily.FOR_APPROVE;

  @Inject WorkflowDefinitionService definitionService;
  @Inject WorkflowBindingService bindingService;
  @Inject WorkflowBindingRepository bindingRepository;
  @Inject ProductRepository productRepository;
  @Inject ReactiveMongoClient mongoClient;
  @Inject TenantContext tenantContext;

  @BeforeEach
  void setUp() {
    tenantContext.setTenantId("AR");
    definitions().deleteMany(new Document()).await().indefinitely();
    bindingRepository.deleteAll().await().indefinitely();
    productRepository.deleteAll().await().indefinitely();
    productRepository
        .persist(Product.builder().id("p1").tenantId("AR").productId(PRODUCT).version(1).build())
        .await()
        .indefinitely();
  }

  @Test
  void currentWorkflowsCanBePublishedAndReadBackUnchanged() {
    for (WorkflowFamily family : WorkflowFamily.values()) {
      WorkflowDefinition definition = BundledDefinitions.load("AR", family);
      publish(definition);

      assertEquals(
          definition,
          definitionService.getVersion(definition.definitionId(), 1).await().indefinitely());
    }
  }

  @Test
  void definitionIsANativeDocumentThatCanBeQueriedByStep() {
    publish(version(1));

    Document stored =
        definitions()
            .find(Filters.eq("transitions.steps.step", "BUILD_CONTRACT"))
            .collect()
            .first()
            .await()
            .indefinitely();

    assertEquals("AR:for-approve:1", stored.getString("_id"));
    assertEquals(
        "operator", stored.get("publication", Document.class).getString("publishedBy"));
    assertNotNull(stored.get("publication", Document.class).getDate("publishedAt"));
  }

  @Test
  void publishedVersionCannotBeReplaced() {
    publish(version(1));
    WorkflowDefinition changed =
        new WorkflowDefinition(
            1,
            "AR",
            DEFINITION,
            1,
            WorkflowFamily.CONFIRMATION_AGGREGATE,
            BundledDefinitions.load("AR", WorkflowFamily.CONFIRMATION_AGGREGATE).entryStates(),
            BundledDefinitions.load("AR", WorkflowFamily.CONFIRMATION_AGGREGATE).transitions());

    assertThrows(ConflictException.class, () -> publish(changed));

    assertEquals(version(1), definitionService.getVersion(DEFINITION, 1).await().indefinitely());
  }

  @Test
  void definitionOfAnotherTenantIsRefused() {
    String json = WorkflowDefinitionJson.write(BundledDefinitions.load("PNPG", TYPE));

    assertThrows(
        InvalidWorkflowDefinitionException.class,
        () -> definitionService.publish(json, "operator"));
    assertEquals(0, definitions().countDocuments().await().indefinitely());
  }

  @Test
  void definitionPublishedForATenantIsNotVisibleToAnother() {
    publish(version(1));
    tenantContext.setTenantId("PNPG");

    var lookup = definitionService.getVersion(DEFINITION, 1).await();

    assertThrows(ResourceNotFoundException.class, lookup::indefinitely);
  }

  @Test
  void missingVersionIsNotReplacedByTheLatestOne() {
    publish(version(2));

    var lookup = definitionService.getVersion(DEFINITION, 1).await();

    assertThrows(ResourceNotFoundException.class, lookup::indefinitely);
  }

  @Test
  void documentChangedByHandIsRefusedWhenRead() {
    publish(version(1));
    definitions()
        .updateOne(
            Filters.eq("_id", "AR:for-approve:1"),
            new Document("$set", new Document("skipApproval", true)))
        .await()
        .indefinitely();

    var lookup = definitionService.getVersion(DEFINITION, 1).await();

    assertThrows(InvalidWorkflowDefinitionException.class, lookup::indefinitely);
  }

  @Test
  void activationRollbackAndRemovalAreRecorded() {
    publish(version(1));
    publish(version(2));
    assertNull(active());

    bind(1, "first rollout", "alice");
    bind(2, "new receipt", "alice");
    bind(2, "repeated request", "alice");
    assertEquals(2, active());
    bind(1, "rollback", "bob");
    assertEquals(1, active());
    bindingService.unbind(PRODUCT, TYPE, "back to default", "bob").await().indefinitely();
    assertNull(active());

    List<WorkflowBindingChange> history = binding().getHistory();
    assertEquals(4, history.size());
    assertEquals(List.of(1L, 2L, 3L, 4L), history.stream().map(h -> h.getRevision()).toList());
    WorkflowBindingChange rollback = history.get(2);
    assertEquals(2, rollback.getPreviousDefinitionVersion());
    assertEquals(1, rollback.getDefinitionVersion());
    assertEquals("rollback", rollback.getReason());
    assertEquals("bob", rollback.getChangedBy());
    assertNotNull(rollback.getChangedAt());
    assertNull(history.get(3).getDefinitionId());

    bind(2, "enabled again", "alice");
    assertEquals(2, active());
    assertEquals(5, binding().getHistory().size());
  }

  @Test
  void failedActivationLeavesTheBindingUnchanged() {
    publish(version(1));
    WorkflowDefinition otherType = BundledDefinitions.load("AR", WorkflowFamily.CONFIRMATION);
    publish(otherType);
    bind(1, "first rollout", "alice");

    assertThrows(ResourceNotFoundException.class, () -> bind(7, "missing version", "alice"));
    var wrongType =
        bindingService
            .bind(
                PRODUCT,
                TYPE,
                new WorkflowBindingRequest(otherType.definitionId(), 1, "wrong type"),
                "alice")
            .await();
    assertThrows(InvalidRequestException.class, wrongType::indefinitely);
    var wrongProduct =
        bindingService
            .bind("prod-missing", TYPE, new WorkflowBindingRequest(DEFINITION, 1, "x"), "alice")
            .await();
    assertThrows(ResourceNotFoundException.class, wrongProduct::indefinitely);

    assertEquals(1, active());
    assertEquals(1, binding().getHistory().size());
  }

  @Test
  void changeBasedOnAnOldReadIsNotApplied() {
    publish(version(1));
    publish(version(2));
    bind(1, "first rollout", "alice");
    WorkflowBinding readByBob = binding();
    bind(2, "new receipt", "alice");
    WorkflowBindingChange change =
        WorkflowBindingChange.builder()
            .revision(readByBob.getRevision() + 1)
            .definitionId(DEFINITION)
            .definitionVersion(1)
            .build();

    assertFalse(bindingRepository.apply(readByBob, change).await().indefinitely());
    change.setRevision(binding().getRevision() + 1);
    assertTrue(bindingRepository.apply(binding(), change).await().indefinitely());
  }

  private WorkflowDefinition version(int version) {
    WorkflowDefinition definition = BundledDefinitions.load("AR", TYPE);
    return new WorkflowDefinition(
        definition.schemaVersion(),
        definition.tenantId(),
        definition.definitionId(),
        version,
        definition.workflowType(),
        definition.entryStates(),
        definition.transitions());
  }

  private void publish(WorkflowDefinition definition) {
    definitionService
        .publish(WorkflowDefinitionJson.write(definition), "operator")
        .await()
        .indefinitely();
  }

  private void bind(int version, String reason, String actor) {
    bindingService
        .bind(PRODUCT, TYPE, new WorkflowBindingRequest(DEFINITION, version, reason), actor)
        .await()
        .indefinitely();
  }

  private Integer active() {
    var active = bindingService.findActive(PRODUCT, TYPE).await().indefinitely();
    return active == null ? null : active.getDefinitionVersion();
  }

  private WorkflowBinding binding() {
    return bindingRepository.findBinding(PRODUCT, TYPE).await().indefinitely();
  }

  private ReactiveMongoCollection<Document> definitions() {
    return mongoClient.getDatabase("selcProduct").getCollection("workflowDefinitions");
  }
}
