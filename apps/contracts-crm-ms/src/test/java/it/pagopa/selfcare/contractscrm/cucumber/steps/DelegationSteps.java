package it.pagopa.selfcare.contractscrm.cucumber.steps;

import static com.github.tomakehurst.wiremock.client.WireMock.created;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.noContent;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.mongodb.client.MongoClient;
import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.restassured.response.Response;
import it.pagopa.selfcare.contractscrm.repository.ContractDelegationRepository;
import it.pagopa.selfcare.contractscrm.testsupport.JwtTestResource;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.Document;
import org.eclipse.microprofile.config.inject.ConfigProperty;

public class DelegationSteps {
  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final String PRODUCT = "prod-pagopa";
  private static final String EVENT_HUB = "/sc-contractscrmdelegations/messages";
  private static final String WEBHOOK = "/webhooks/notify";
  private static final Instant DELETED_AT = Instant.parse("2026-01-02T00:00:00Z");

  @Inject ContractDelegationRepository repository;
  @Inject MongoClient mongoClient;
  @Inject ObjectMapper json;
  @ConfigProperty(name = "quarkus.mongodb.database") String database;
  @ConfigProperty(name = "test.stub-port", defaultValue = "0") int stubPort;
  private WireMock stub;
  private Response response;
  private String delegationIdBeforeDeletion;

  @Before
  public void resetScenario() {
    stub = new WireMock("127.0.0.1", stubPort);
    stub.resetMappings();
    stub.resetRequests();
    repository.deleteAll().await().atMost(TIMEOUT);
    stub.register(post(urlEqualTo("/token/service"))
        .withRequestBody(equalToJson("{\"tenantId\":\"AR\"}"))
        .willReturn(okJson("{\"access_token\":\"test-session\",\"token_type\":\"Bearer\",\"expires_in\":300}")));
    stub.register(post(urlEqualTo(EVENT_HUB)).willReturn(created()));
    stub.register(post(urlEqualTo(WEBHOOK)).willReturn(noContent()));
  }

  @Given("active contracts exist for {string}, {string} and {string}")
  public void activeContracts(String owner, String member, String recipient) {
    for (String institution : List.of(owner, member, recipient)) {
      stub.register(onboarding(institution).willReturn(okJson("""
          {"items":[{
            "createdAt":"2026-02-25T09:15:24.059",
            "updatedAt":"2026-02-25T09:16:00",
            "expiringDate":"2027-02-25T10:15:24+01:00",
            "activatedAt":"2026-02-25T10:17:24.059+01:00",
            "institution":{"paymentServiceProvider":{"contractId":"contract-%s"}}
          }]}
          """.formatted(institution))));
    }
  }

  @Given("no onboarding exists for {string}")
  public void missingContract(String institution) {
    stub.register(onboarding(institution).willReturn(okJson("{\"items\":[]}")));
  }

  private MappingBuilder onboarding(String institution) {
    return get(urlPathEqualTo("/v1/onboarding"))
        .withHeader("Authorization", equalTo("Bearer test-session"))
        .withHeader("X-Tenant-Id", equalTo("AR"))
        .withQueryParam("productId", equalTo(PRODUCT))
        .withQueryParam("institutionId", equalTo(institution))
        .withQueryParam("status", equalTo("COMPLETED"));
  }

  @When("the webhook delivers {string} from {string} to {string}")
  public void deliver(String type, String from, String to) {
    deliver(type, from, to, "ACTIVE", "2026-01-01T00:00:00Z");
  }

  @When("the webhook delivers a {string} event for {string} from {string} to {string}")
  public void deliverDeletion(String status, String type, String from, String to) {
    delegationIdBeforeDeletion = response.jsonPath().getString("id");
    deliver(type, from, to, status, DELETED_AT.toString());
  }

  private void deliver(String type, String from, String to, String status, String updatedAt) {
    response = given().auth().oauth2(JwtTestResource.validToken()).contentType("application/json")
        .body(Map.of("topic", "SC-Delegations", "tenantId", "AR", "productId", PRODUCT,
            "payload", Map.of("productId", PRODUCT, "type", type, "from", from, "to", to,
                "status", status, "updatedAt", updatedAt)))
        .post("/v1/delegations/notify");
  }

  @Then("the response status is {int}")
  public void status(int expected) {
    response.then().statusCode(expected);
  }

  @Then("one delegation is stored")
  public void oneDelegation() {
    assertEquals(1L, repository.count().await().atMost(TIMEOUT));
  }

  @Then("no delegation is stored")
  public void noDelegations() {
    assertEquals(0L, repository.count().await().atMost(TIMEOUT));
  }

  @Then("no CRM notification was published")
  public void noPublication() {
    stub.verifyThat(0, postRequestedFor(urlEqualTo(EVENT_HUB)));
    stub.verifyThat(0, postRequestedFor(urlEqualTo(WEBHOOK)));
  }

  @Then("MongoDB stores {string} as deleted without a destination and preserves {string} with contract {string}")
  public void storedDeletion(String slot, String otherSlot, String otherContract) {
    Document stored = mongoClient.getDatabase(database).getCollection("contractDelegations")
        .find(new Document("_id", delegationIdBeforeDeletion)).first();
    assertNotNull(stored, "Deletion must update the original MongoDB document");
    assertEquals("contract-owner", stored.getString("contractId"));
    assertEquals("contract-owner", stored.get("contract", Document.class).getString("id"));
    Document deleted = stored.get(slot, Document.class);
    assertNotNull(deleted, "Deletion must retain the slot's status and date");
    assertFalse(deleted.containsKey("institutionId"));
    assertFalse(deleted.containsKey("id"));
    assertEquals("DELETED", deleted.getString("status"));
    assertEquals(DELETED_AT, deleted.getDate("date").toInstant());
    Document other = stored.get(otherSlot, Document.class);
    assertEquals(otherContract, other.getString("id"));
    assertEquals("ACTIVE", other.getString("status"));
  }

  @Then("no additional CRM notification was published")
  public void noAdditionalPublication() {
    stub.verifyThat(1, postRequestedFor(urlEqualTo(EVENT_HUB)));
    stub.verifyThat(1, postRequestedFor(urlEqualTo(WEBHOOK)));
  }

  @Then("the complete delegation is published to Event Hub and the webhook")
  public void published() throws Exception {
    JsonNode expected = json.readTree(response.asString());
    assertEquals("contract-owner", expected.at("/contract/id").asText());
    assertEquals(
        Instant.parse("2026-02-25T09:17:24.059Z"),
        Instant.parse(expected.at("/contract/date").asText()));
    assertEquals("contract-member", expected.at("/membership/id").asText());
    assertEquals("contract-recipient", expected.at("/recipient/id").asText());
    var events = stub.find(postRequestedFor(urlEqualTo(EVENT_HUB)));
    var forwards = stub.find(postRequestedFor(urlEqualTo(WEBHOOK)));
    assertEquals(1, events.size());
    assertEquals(1, forwards.size());
    JsonNode event = json.readTree(events.get(0).getBodyAsString());
    assertEquals(7, event.size());
    assertEquals(4, UUID.fromString(event.path("eventId").asText()).version());
    assertEquals(expected.at("/contract/institutionId"), event.path("institutionId"));
    assertEquals(PRODUCT, event.path("productId").asText());
    assertEquals("contract-owner", event.path("contractId").asText());
    assertEquals("contract-member", event.path("membership_id").asText());
    assertEquals("contract-recipient", event.path("recipient_id").asText());
    assertEquals(
        Instant.parse(expected.path("updatedAt").asText()),
        Instant.parse(event.path("updatedAt").asText()));
    JsonNode forwarded = json.readTree(forwards.get(0).getBodyAsString());
    assertEquals("AR", forwarded.path("tenantId").asText());
    assertEquals(PRODUCT, forwarded.path("productId").asText());
    assertEquals("SC-ContractsCRMDelegations", forwarded.path("topic").asText());
    assertEquals(expected, json.readTree(forwarded.path("payload").asText()));
  }
}
