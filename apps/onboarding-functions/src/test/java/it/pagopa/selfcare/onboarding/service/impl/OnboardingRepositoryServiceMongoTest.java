package it.pagopa.selfcare.onboarding.service.impl;

import static com.mongodb.client.model.Filters.eq;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import it.pagopa.selfcare.onboarding.context.TenantDataIsolation;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistries;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.GenericContainer;

/** Checks on a real MongoDB the conditions that protect onboardings changed by someone else. */
class OnboardingRepositoryServiceMongoTest {

  private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 10, 0);
  private static final GenericContainer<?> MONGO =
      new GenericContainer<>("mongo:7.0").withExposedPorts(27017);

  private static MongoClient client;
  private static MongoDatabase database;

  private MongoCollection<Document> onboardings;
  private OnboardingRepositoryServiceImpl service;

  @BeforeAll
  static void startMongo() {
    MONGO.start();
    client =
        MongoClients.create(
            "mongodb://%s:%d".formatted(MONGO.getHost(), MONGO.getMappedPort(27017)));
    database =
        client
            .getDatabase("test")
            .withCodecRegistry(
                CodecRegistries.fromRegistries(
                    com.mongodb.MongoClientSettings.getDefaultCodecRegistry(),
                    CodecRegistries.fromProviders(
                        PojoCodecProvider.builder().automatic(true).build())));
  }

  @AfterAll
  static void stopMongo() {
    client.close();
    MONGO.stop();
  }

  @BeforeEach
  void setup() {
    onboardings = database.getCollection("onboardings");
    onboardings.drop();
    MongoCollection<Onboarding> typed = database.getCollection("onboardings", Onboarding.class);
    OnboardingRepository repository = mock(OnboardingRepository.class);
    when(repository.mongoCollection()).thenReturn(typed);
    doAnswer(invocation -> typed.insertOne(invocation.getArgument(0)))
        .when(repository)
        .persist(any(Onboarding.class));
    TenantDataIsolation isolation = mock(TenantDataIsolation.class);
    when(isolation.tenantFilter())
        .thenAnswer(
            ignored -> new Document("tenantId", new Document("$in", Arrays.asList("AR", null))));
    service = new OnboardingRepositoryServiceImpl(repository, isolation);
  }

  @Test
  void updateStatus_appliesTheTransitionAndItsReplay() {
    insert(onboarding("id", "REQUEST"));

    assertTrue(service.updateStatus("id", "REQUEST", "PENDING", NOW));
    Document applied = find("id");
    assertTrue(service.updateStatus("id", "REQUEST", "PENDING", NOW.plusMinutes(1)));

    assertEquals("PENDING", status("id"));
    // Any other write on a completed onboarding would notify it again
    assertEquals(applied, find("id"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"REJECTED", "DELETED", "OVERRIDDEN"})
  void updateStatus_doesNotReopenAnOnboardingClosedInTheMeantime(String closedStatus) {
    insert(onboarding("id", closedStatus));

    assertFalse(service.updateStatus("id", "PENDING", "COMPLETED", NOW));

    assertEquals(closedStatus, status("id"));
  }

  @Test
  void updateStatus_leavesOtherTenantsAndEnginesUnchanged() {
    insert(onboarding("other-tenant", "REQUEST").append("tenantId", "PNPG"));
    insert(onboarding("worker", "REQUEST").append("engine", "WORKER"));
    insert(onboarding("durable", "REQUEST").append("engine", "DURABLE"));

    assertFalse(service.updateStatus("other-tenant", "REQUEST", "PENDING", NOW));
    assertFalse(service.updateStatus("worker", "REQUEST", "PENDING", NOW));
    assertTrue(service.updateStatus("durable", "REQUEST", "PENDING", NOW));
  }

  @ParameterizedTest
  @ValueSource(strings = {"COMPLETED", "REJECTED", "DELETED", "OVERRIDDEN"})
  void failure_doesNotReplaceAFinalStatus(String finalStatus) {
    insert(onboarding("id", finalStatus));

    assertFalse(service.updateStatusAndInstanceId("id", "FAILED", "instance", NOW));

    assertEquals(finalStatus, status("id"));
  }

  @Test
  void failure_isRecordedOnlyByTheOwner() {
    insert(onboarding("durable", "PENDING"));
    insert(onboarding("worker", "PENDING").append("engine", "WORKER"));

    assertTrue(service.updateStatusAndInstanceId("durable", "FAILED", "instance", NOW));
    assertFalse(service.updateStatusAndInstanceId("worker", "FAILED", "instance", NOW));

    assertEquals("instance", find("durable").getString("workflowInstanceId"));
    assertEquals("PENDING", status("worker"));
  }

  @Test
  void closeByQuery_cancelsThePendingWorkOfTheTenantOnly() {
    insert(
        onboarding("worker", "PENDING")
            .append("engine", "WORKER")
            .append("revision", 3L)
            .append("pendingCommand", new Document("commandId", "command")));
    insert(onboarding("durable", "PENDING"));
    insert(onboarding("completed", "COMPLETED"));
    insert(onboarding("other-tenant", "PENDING").append("tenantId", "PNPG"));

    service.closeByQuery(
        new Document("productId", "prod").append("status", new Document("$in", List.of("PENDING"))),
        "OVERRIDDEN",
        NOW);

    assertEquals("OVERRIDDEN", status("worker"));
    assertEquals(4L, find("worker").getLong("revision"));
    assertFalse(find("worker").containsKey("pendingCommand"));
    assertEquals("OVERRIDDEN", status("durable"));
    assertEquals("COMPLETED", status("completed"));
    assertEquals("PENDING", status("other-tenant"));
  }

  @Test
  void updateExpiringDate_keepsTheFieldsChangedInTheMeantime() {
    insert(onboarding("id", "TOBEVALIDATED").append("engine", "WORKER").append("revision", 2L));

    service.updateExpiringDate("id", NOW.plusDays(30), NOW);

    Document updated = find("id");
    assertNotNull(updated.getDate("expiringDate"));
    assertEquals("WORKER", updated.getString("engine"));
    assertEquals(2L, updated.getLong("revision"));
  }

  @Test
  void insertIfAbsent_keepsTheExistingOnboarding() {
    Onboarding child = new Onboarding();
    child.setId("child");
    child.setProductId("prod");

    assertTrue(service.insertIfAbsent(child));
    child.setProductId("changed");
    assertFalse(service.insertIfAbsent(child));

    assertEquals("prod", find("child").getString("productId"));
  }

  private void insert(Document onboarding) {
    onboardings.insertOne(onboarding);
  }

  private static Document onboarding(String id, String status) {
    return new Document("_id", id)
        .append("tenantId", "AR")
        .append("productId", "prod")
        .append("status", status);
  }

  private Document find(String id) {
    return onboardings.find(eq("_id", id)).first();
  }

  private String status(String id) {
    return find(id).getString("status");
  }
}
