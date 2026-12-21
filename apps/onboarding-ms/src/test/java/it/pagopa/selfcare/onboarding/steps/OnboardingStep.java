package it.pagopa.selfcare.onboarding.steps;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Indexes;
import com.mongodb.client.model.Updates;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkiverse.cucumber.CucumberOptions;
import io.quarkiverse.cucumber.CucumberQuarkusTest;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import it.pagopa.selfcare.onboarding.common.*;
import it.pagopa.selfcare.onboarding.controller.OnboardingController;
import it.pagopa.selfcare.onboarding.controller.request.*;
import it.pagopa.selfcare.onboarding.entity.*;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.service.impl.ProductServiceImpl;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.MediaType;
import java.io.File;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.openapi.quarkus.core_json.api.InstitutionApi;
import org.openapi.quarkus.core_json.model.GeoTaxonomies;
import org.openapi.quarkus.core_json.model.InstitutionResponse;
import org.openapi.quarkus.core_json.model.InstitutionsResponse;
import org.openapi.quarkus.core_json.model.OnboardedProductResponse;
import org.openapi.quarkus.onboarding_functions_json.api.OrchestrationApi;
import org.openapi.quarkus.onboarding_functions_json.model.OrchestrationResponse;
import org.testcontainers.containers.ComposeContainer;
import org.testcontainers.containers.wait.strategy.Wait;

@CucumberOptions(
        features = "src/test/resources/features",
        glue = {"it.pagopa.selfcare.onboarding"},
        plugin = {
                "html:target/cucumber-report/cucumber.html",
                "json:target/cucumber-report/cucumber.json"
        },
        tags = "@Onboarding or @Health")
@TestHTTPEndpoint(OnboardingController.class)
@TestProfile(IntegrationProfile.class)
@Slf4j
public class OnboardingStep extends CucumberQuarkusTest {

  private ValidatableResponse validatableResponse;
  private static ObjectMapper objectMapper;
  private static String tokenTest;
  private static String tokenTestPnpg;
  private static final String JWT_BEARER_TOKEN_ENV = "custom.jwt-token-test";
  private static final String TENANT_ID = "AR";
  private static final String PNPG_TENANT_ID = "PNPG";
  private static final String PNPG_ONBOARDING_ID = "5d1f6c7e-3b2a-4e8f-9a10-0c2b3d4e5f60";
  private static final String ISOLATION_PRODUCT_ID = "prod-tenant-isolation";
  private static final String MOCK_SERVER_URL = "http://localhost:1080";
  private static final String PRODUCT_REQUEST_MATCHER = "{\"path\":\"/product.*\"}";
  private static final String CONTRACT_UPDATE_REFERENCE_ID = "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e01";
  private static final String CONTRACT_UPDATE_PENDING_ID = "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e02";
  private static final String CONTRACT_UPDATE_COMPLETED_ID = "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e03";
  private static final String CONTRACT_UPDATE_MISSING_REFERENCE_ID = "7c4d5f0e-1a2b-4c3d-8e9f-0a1b2c3d4e04";
  private static final String DOCUMENT_MS_DATABASE = "selcDocument";

  @InjectMock @RestClient OrchestrationApi orchestrationApi;
  @InjectMock @RestClient InstitutionApi institutionApi;

  @Inject ScenarioContext context;

  static MongoDatabase mongoDatabase;

  static ComposeContainer composeContainer;

  public static void main(String[] args) {
    runMain(OnboardingStep.class, args);
  }

  @BeforeAll
  static void setup() {
    tokenTest = ConfigProvider.getConfig().getValue(JWT_BEARER_TOKEN_ENV, String.class);
    tokenTestPnpg = ConfigProvider.getConfig().getValue("custom.jwt-token-test-pnpg", String.class);
    objectMapper = new ObjectMapper();
    objectMapper.registerModule(new JavaTimeModule());
    Vertx vertx = Vertx.vertx();
    vertx
            .getOrCreateContext()
            .config()
            .put("quarkus.vertx.event-loop-blocked-check-interval", 5000);

    log.info("Starting test containers...");

    composeContainer = new ComposeContainer(new File("src/test/resources/docker-compose.yml"))
            .withPull(true)
            .waitingFor("mongo-db", Wait.forListeningPort())
            .waitingFor("mock-server", Wait.forListeningPort())
            .waitingFor("azure-cli", Wait.forLogMessage(".*BLOBSTORAGE INITIALIZED.*", 1))
            .waitingFor("document-ms", Wait.forListeningPort())
            .withStartupTimeout(Duration.ofMinutes(5));

    composeContainer.start();
    Runtime.getRuntime().addShutdownHook(new Thread(composeContainer::stop));

    assertInstanceOf(ProductServiceImpl.class, Arc.container().instance(ProductService.class).get());
    assertThat(given().baseUri(MOCK_SERVER_URL).port(1080).basePath("")
            .contentType(MediaType.APPLICATION_JSON).body(PRODUCT_REQUEST_MATCHER)
            .put("/mockserver/retrieve?type=ACTIVE_EXPECTATIONS")
            .then().statusCode(200).extract().jsonPath().getList("$"))
            .as("Product HTTP expectations must be loaded before scenarios start")
            .isNotEmpty();

    log.info("Test containers started successfully");

    initDb();
    log.debug("Init completed");
  }

  @BeforeEach
  void init() {
    when(orchestrationApi.apiStartOnboardingOrchestrationGet(any(), any()))
            .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));
    mockMSCoreResponses();
  }

  @io.cucumber.java.Before
  public void clearProductRequests() {
    given().baseUri(MOCK_SERVER_URL).port(1080).basePath("")
            .contentType(MediaType.APPLICATION_JSON).body(PRODUCT_REQUEST_MATCHER)
            .put("/mockserver/clear?type=log").then().statusCode(200);
  }

  @io.cucumber.java.After
  public void verifyProductRequests() throws JsonProcessingException {
    String exchanges = given().baseUri(MOCK_SERVER_URL).port(1080).basePath("")
            .contentType(MediaType.APPLICATION_JSON).body(PRODUCT_REQUEST_MATCHER)
            .put("/mockserver/retrieve?type=REQUEST_RESPONSES")
            .then().statusCode(200).extract().asString();
    for (JsonNode exchange : objectMapper.readTree(exchanges)) {
      JsonNode request = exchange.path("httpRequest");
      String path = request.path("path").asText();
      assertEquals("matched", firstHeader(exchange.path("httpResponse").path("headers"), "X-Product-Mock"),
              () -> "Unexpected Product request: " + request.path("method").asText() + " " + path);
      String tenant = firstHeader(request.path("headers"), "X-Tenant-Id");
      assertTrue(path.startsWith("/product/") && !path.startsWith("/product/" + tenant + "/"),
              "Product path must not embed tenantId");
      assertEquals(tenant, firstQuery(request.path("queryStringParameters"), "tenantId"),
              "Product tenantId query must match the tenant header");
      String expectedToken = "PNPG".equals(tenant) ? tokenTestPnpg : tokenTest;
      assertTrue(("Bearer " + expectedToken).equals(firstHeader(request.path("headers"), "Authorization")),
              "Product Authorization must match the request tenant");
    }
  }

  private static String firstQuery(JsonNode parameters, String name) {
    if (parameters == null || parameters.isMissingNode() || parameters.isNull()) {
      return null;
    }
    JsonNode value = parameters.get(name);
    if (value == null || value.isNull() || value.isMissingNode()) {
      return null;
    }
    return value.isArray() ? value.path(0).asText() : value.asText();
  }

  private static String firstHeader(JsonNode headers, String name) {
    var entries = headers.fields();
    while (entries.hasNext()) {
      var entry = entries.next();
      if (name.equalsIgnoreCase(entry.getKey())) {
        return entry.getValue().path(0).asText();
      }
    }
    return null;
  }

  private static void initDb() {
    ManagedContext requestContext = Arc.container().requestContext();
    requestContext.activate();
    try {
      Arc.container().instance(it.pagopa.selfcare.tenant.TenantContext.class)
              .get()
              .setTenantId(TENANT_ID);
      mongoDatabase = IntegrationProfile.getMongoClientConnection();

      Onboarding onboarding = createDummyOnboarding();
      Onboarding duplicatedOnboardingPA = createOnboardingForConflictScenario();
      Onboarding contractUpdateOnboarding = createOnboardingForContractUpdateScenario();
      Token token = createDummyToken();
      Onboarding pnpgOnboarding = createTenantIsolationOnboarding(PNPG_ONBOARDING_ID, PNPG_TENANT_ID);
      Onboarding arIsolationOnboarding =
              createTenantIsolationOnboarding(UUID.randomUUID().toString(), TENANT_ID);
      arIsolationOnboarding.setProductId("prod-tenant-isolation-ar");
      Uni.combine().all().unis(pnpgOnboarding.persist(), arIsolationOnboarding.persist())
              .discardItems().await().indefinitely();

      Uni.combine().all().unis(
                      createContractUpdateCompletionOnboarding(CONTRACT_UPDATE_REFERENCE_ID, null,
                              WorkflowType.CONTRACT_REGISTRATION, OnboardingStatus.COMPLETED).persist(),
                      createContractUpdateCompletionOnboarding(CONTRACT_UPDATE_PENDING_ID, CONTRACT_UPDATE_REFERENCE_ID,
                              WorkflowType.CONTRACT_UPDATE, OnboardingStatus.PENDING).persist(),
                      createContractUpdateCompletionOnboarding(CONTRACT_UPDATE_COMPLETED_ID, CONTRACT_UPDATE_REFERENCE_ID,
                              WorkflowType.CONTRACT_UPDATE, OnboardingStatus.COMPLETED).persist(),
                      createContractUpdateCompletionOnboarding(CONTRACT_UPDATE_MISSING_REFERENCE_ID,
                              UUID.randomUUID().toString(), WorkflowType.CONTRACT_UPDATE, OnboardingStatus.PENDING).persist())
              .discardItems()
              .await().indefinitely();
      seedContractUpdateDocument();

      Uni.combine().all().unis(
                      onboarding.persist(),
                      duplicatedOnboardingPA.persist(),
                      contractUpdateOnboarding.persist(),
                      token.persist()
              ).asTuple()
              .invoke(tuple -> {
                var persistedOnboarding = (Onboarding) tuple.getItem1();
                var duplicatedOnboarding = (Onboarding) tuple.getItem2();
                var persistedContractUpdateOnboarding = (Onboarding) tuple.getItem3();
                var persistedToken = (Token) tuple.getItem4();

                assertNotNull(persistedOnboarding.getId());
                assertNotNull(duplicatedOnboarding.getId());
                assertNotNull(persistedContractUpdateOnboarding.getId());
                assertNotNull(persistedToken.getId());

                mongoDatabase.getCollection("onboardings")
                        .createIndex(Indexes.ascending("createdAt"));
              })
              .await().indefinitely();
    } finally {
      requestContext.terminate();
    }
  }

  private static RequestSpecification authenticatedRequest() {
    return authenticatedRequest(TENANT_ID);
  }

  private static RequestSpecification authenticatedRequest(String tenantId) {
    return given()
            .header("Authorization", "Bearer " + ("PNPG".equals(tenantId) ? tokenTestPnpg : tokenTest))
            .header("X-Tenant-Id", tenantId);
  }

  @Given("I have a request object named {string}")
  public void iHaveRequestObjectNamed(String name) {
    context.storeRequestBody(name);
  }

  @Given("the {string} onboarding for product {string} and tax code {string} is marked completed")
  public void markOnboardingCompleted(String institutionType, String productId, String taxCode) {
    long modifiedCount = mongoDatabase.getCollection("onboardings")
            .updateOne(Filters.and(
                            Filters.eq("tenantId", TENANT_ID),
                            Filters.eq("productId", productId),
                            Filters.eq("institution.taxCode", taxCode),
                            Filters.eq("institution.institutionType", institutionType),
                            Filters.eq("status", OnboardingStatus.REQUEST.name())),
                    Updates.set("status", OnboardingStatus.COMPLETED.name()))
            .getModifiedCount();
    assertEquals(1, modifiedCount,
            "Expected one REQUEST onboarding to mark completed for product " + productId
                    + ", taxCode " + taxCode + " and institutionType " + institutionType);
  }

  @When("I send a {word} request to {string} with tenant header {string} and token of tenant {string}")
  public void sendRequestWithTenantContext(String method, String url, String header, String tokenTenant) {
    RequestSpecification request = given();
    if (!"none".equals(tokenTenant)) {
      request.header("Authorization", "Bearer " + ("PNPG".equals(tokenTenant) ? tokenTestPnpg : tokenTest));
    }
    if (!"none".equals(header)) {
      request.header("X-Tenant-Id", header);
    }
    validatableResponse = request.when().request(method, url).then();
  }

  @Then("the response items count is {int}")
  public void verifyItemsCount(int count) {
    assertEquals(count, validatableResponse.extract().jsonPath().getList("items").size());
  }

  @Then("the stored onboarding {string} still has tenant {string} and recipient code {string}")
  public void verifyStoredOnboarding(String onboardingId, String tenant, String recipientCode) {
    Document stored = mongoDatabase.getCollection("onboardings")
            .find(Filters.eq("_id", onboardingId)).first();
    assertNotNull(stored);
    assertEquals(tenant, stored.getString("tenantId"));
    assertEquals(recipientCode, stored.get("billing", Document.class).getString("recipientCode"));
  }

  @Then("the {string} onboarding for product {string} and tax code {string} remains in status {string}")
  public void verifyOnboardingStatus(String institutionType, String productId, String taxCode, String status) {
    long count = mongoDatabase.getCollection("onboardings")
            .countDocuments(Filters.and(
                    Filters.eq("tenantId", TENANT_ID),
                    Filters.eq("productId", productId),
                    Filters.eq("institution.taxCode", taxCode),
                    Filters.eq("institution.institutionType", institutionType),
                    Filters.eq("status", status)));
    assertEquals(1, count,
            "Expected one " + institutionType + " onboarding to remain in status " + status
                    + " for product " + productId + " and taxCode " + taxCode);
  }

  @When("I send a HEAD request to verify product {string} for tax code {string} and institution type {string}")
  public void verifyOnboardingByInstitutionType(String productId, String taxCode, String institutionType) {
    RequestSpecification requestSpecification = authenticatedRequest()
            .queryParam("productId", productId)
            .queryParam("taxCode", taxCode)
            .queryParam("origin", "SELC")
            .queryParam("originId", taxCode);
    if (!"NONE".equals(institutionType)) {
      requestSpecification.queryParam("institutionType", institutionType);
    }
    validatableResponse = requestSpecification.head("/verify").then();
  }

  @When("I send a HEAD request to verify product {string} for tax code {string} and institution type {string} with origin {string}")
  public void verifyOnboardingByOrigin(String productId, String taxCode, String institutionType, String origin) {
    RequestSpecification requestSpecification = authenticatedRequest()
            .queryParam("productId", productId)
            .queryParam("origin", origin)
            .queryParam("originId", "another-origin-id")
            .queryParam("institutionType", institutionType);
    if (!taxCode.isBlank()) {
      requestSpecification.queryParam("taxCode", taxCode);
    }
    validatableResponse = requestSpecification.head("/verify").then();
  }

  @When("I request product {string} for tenant {string}")
  public void requestProduct(String productId, String tenantId) {
    validatableResponse = authenticatedRequest(tenantId).basePath("")
            .pathParam("productId", productId)
            .get("/product-http-contract/product/{productId}").then();
  }

  @When("I request the expiration of product {string} for tenant {string}")
  public void requestProductExpiration(String productId, String tenantId) {
    validatableResponse = authenticatedRequest(tenantId).basePath("")
            .pathParam("productId", productId)
            .get("/product-http-contract/expiration/{productId}").then();
  }

  @Then("the product-ms calls of tenant {string} were sent to host {string}")
  public void verifyProductRouting(String tenant, String host) throws JsonProcessingException {
    String exchanges = given().baseUri(MOCK_SERVER_URL).port(1080).basePath("")
            .contentType(MediaType.APPLICATION_JSON).body(PRODUCT_REQUEST_MATCHER)
            .put("/mockserver/retrieve?type=REQUEST_RESPONSES")
            .then().statusCode(200).extract().asString();
    JsonNode recorded = objectMapper.readTree(exchanges);
    assertFalse(recorded.isEmpty(), "product-ms was not called");
    for (JsonNode exchange : recorded) {
      JsonNode headers = exchange.path("httpRequest").path("headers");
      assertEquals(tenant, firstHeader(headers, "X-Tenant-Id"));
      assertEquals(host, firstHeader(headers, "Host"));
    }
  }

  @Then("the product expiration is {int} days")
  public void verifyProductExpiration(int days) {
    assertEquals(days, validatableResponse.extract().as(Integer.class));
  }

  @When("I send a POST request to {string} with this request")
  public void iSendPostRequestWithNamedRequest(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingDefaultRequest request =
            objectMapper.readValue(requestBody, OnboardingDefaultRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request for PNPG to {string} with this request")
  public void iSendPostRequestWithNamedRequestForPnpg(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingPgRequest request = objectMapper.readValue(requestBody, OnboardingPgRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest("PNPG")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request for user to {string} with this request")
  public void iSendPostRequestWithNamedRequestForUser(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingUserRequest request = objectMapper.readValue(requestBody, OnboardingUserRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request for contract update to {string} with this request")
  public void iSendPostRequestWithNamedRequestForContractUpdate(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingContractUpdateRequest request =
            objectMapper.readValue(requestBody, OnboardingContractUpdateRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I upload the contract {string} to {string} for onboarding {string}")
  public void iUploadContract(String filePath, String url, String onboardingId) {
    validatableResponse =
            authenticatedRequest()
                    .pathParam("onboardingId", onboardingId)
                    .multiPart("contract", new File("src/test/resources/" + filePath), "application/pdf")
                    .when()
                    .put(url)
                    .then();
  }

  @Then("the document-ms contract for onboarding {string} is signed")
  public void verifyDocumentMsContractSigned(String onboardingId) {
    try (MongoClient client = MongoClients.create(
            ConfigProvider.getConfig().getValue("MONGODB_CONNECTION_STRING_AR", String.class))) {
      Document document = client.getDatabase(DOCUMENT_MS_DATABASE).getCollection("documents")
              .find(Filters.eq("onboardingId", onboardingId)).first();
      assertNotNull(document);
      assertNotNull(document.getString("contractSigned"));
      assertEquals(1, document.getInteger("signingStep"));
    }
  }

  @When("I send a POST request for PSP to {string} with this request")
  public void iSendPostRequestWithNamedRequestForPsp(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingPspRequest request = objectMapper.readValue(requestBody, OnboardingPspRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request for import PSP to {string} with this request")
  public void iSendPostRequestWithNamedRequestForImportPsp(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingImportPspRequest request = objectMapper.readValue(requestBody, OnboardingImportPspRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request for import PRV to {string} with this request")
  public void iSendPostRequestWithNamedRequestForImportPrv(String url) throws JsonProcessingException {
    String requestBody = context.getCurrentRequestBody();
    OnboardingDefaultRequest request = objectMapper.readValue(requestBody, OnboardingDefaultRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @Given(
          "I have an onboarding record with onboardingId {string} the current recipient code is {string}")
  public void givenDataCheck(String onboardingId, String recipientCode) {
    assertNotNull(onboardingId);
    assertNotNull(recipientCode);
  }

  @When("I send a PUT request to {string} with {string} and {string}")
  public void doCallApi(String url, String onboardingId, String recipientCode) {
    validatableResponse =
            authenticatedRequest()
                    .pathParam("onboardingId", onboardingId)
                    .queryParam("recipientCode", recipientCode)
                    .when()
                    .put(url)
                    .then();
  }

  @Then("the response status code should be {int}")
  public void verifyStatusCodeResponse(int statusCode) {
    assertEquals(statusCode, validatableResponse.extract().statusCode(),
            () -> "Response body: " + validatableResponse.extract().body().asString());
  }

  @Then("the response should contain the text {string}")
  public void verifyResponseText(String expectedText) {
    String responseBody = validatableResponse.extract().body().asString();
    System.out.println(responseBody);
    assertTrue(responseBody.contains(expectedText), "Response does not contain expected text");
  }

  @Given("I have an empty request object")
  public void givenEmptyRequst() {
    OnboardingDefaultRequest request = new OnboardingDefaultRequest();
    Arrays.stream(request.getClass().getDeclaredFields())
            .forEach(
                    field -> {
                      field.setAccessible(true);
                      try {
                        assertNull(
                                field.get(request),
                                "L'attributo " + field.getName() + " dovrebbe essere nullo");
                      } catch (IllegalAccessException e) {
                        fail("Impossibile accedere all'attributo " + field.getName());
                      }
                    });
  }

  @When("I send a POST request to {string} with empty body")
  @TestSecurity(
          user = "testUser",
          roles = {"admin", "user"})
  public void doCallApi(String url) {
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new OnboardingDefaultRequest())
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a POST request to {string} with the request body")
  @TestSecurity(
          user = "testUser",
          roles = {"admin", "user"})
  public void doCallApi(String url, String onboardingRequest) throws JsonProcessingException {
    OnboardingDefaultRequest request =
            objectMapper.readValue(onboardingRequest, OnboardingDefaultRequest.class);
    assertNotNull(request);
    validatableResponse =
            authenticatedRequest()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @When("I send a duplicated POST request to {string} with the request body")
  @TestSecurity(
          user = "testUser",
          roles = {"admin", "user"})
  public void doCallApiForConflictScenario(String url, String requestBody)
          throws JsonProcessingException {
    OnboardingDefaultRequest request =
            objectMapper.readValue(requestBody, OnboardingDefaultRequest.class);
    validatableResponse =
            authenticatedRequest()
                    .body(request)
                    .when()
                    .post(url)
                    .then();
  }

  @Then("the response body should not be empty")
  public void theResponseBodyShouldNotBeEmpty() {
    String responseBody = validatableResponse.extract().body().asString();
    assertThat(responseBody).isNotEmpty();
  }

  @Then("the response should have field {string} with value {string}")
  public void theResponseShouldHaveFieldWithValue(String fieldName, String expectedValue) {
    String actualValue = validatableResponse.extract().jsonPath().getString(fieldName);
    assertThat(actualValue).isEqualTo(expectedValue);
  }

  @Then("there is a document for onboardings with origin {string} originId {string} and workflowType {string}")
  public void theResponseShouldHaveFieldWithValue(String origin, String originId, String workflowType) {
    Document query = new Document("tenantId", TENANT_ID)
            .append("workflowType", workflowType)
            .append("institution.origin", origin)
            .append("institution.originId", originId);

    assertTrue(mongoDatabase.getCollection("onboardings").countDocuments(query) > 0);
  }

  @AfterAll
  static void destroyDatabase() {
      if (mongoDatabase != null) {
          mongoDatabase.drop();
      }
      if (composeContainer != null) {
          composeContainer.stop();
      }
  }

  // utils
  private static Onboarding createDummyOnboarding() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId(UUID.fromString("89ad7142-24bb-48ad-8504-9c9231137e85").toString());
    onboarding.setTenantId(TENANT_ID);
    onboarding.setProductId("prod-pagopa");
    onboarding.setCreatedAt(LocalDateTime.now());

    Institution institution = new Institution();
    institution.setTaxCode("taxCode");
    institution.setSubunitCode("subunitCode");
    institution.setInstitutionType(InstitutionType.PSP);
    onboarding.setInstitution(institution);

    Billing billing = new Billing();
    billing.setRecipientCode("RC000");
    onboarding.setBilling(billing);

    User user = new User();
    user.setId("actual-user-id");
    user.setRole(PartyRole.MANAGER);
    onboarding.setUsers(List.of(user));

    return onboarding;
  }

  private static Onboarding createTenantIsolationOnboarding(String id, String tenantId) {
    Onboarding onboarding = createDummyOnboarding();
    onboarding.setId(id);
    onboarding.setTenantId(tenantId);
    onboarding.setProductId(ISOLATION_PRODUCT_ID);
    onboarding.getInstitution().setTaxCode("ISOLATION-" + tenantId);
    onboarding.getBilling().setRecipientCode("RC-" + tenantId);
    return onboarding;
  }

  private static Onboarding createOnboardingForConflictScenario() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId(UUID.randomUUID().toString());
    onboarding.setTenantId(TENANT_ID);
    onboarding.setProductId("prod-io");
    onboarding.setStatus(OnboardingStatus.COMPLETED);
    onboarding.setCreatedAt(LocalDateTime.now());
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);

    Institution institution = new Institution();
    institution.setOrigin(Origin.IPA);
    institution.setOriginId("c_l186");
    institution.setDescription("Comune di Tocco da Casauria");
    institution.setTaxCode("00231830688");
    institution.setInstitutionType(InstitutionType.PA);
    onboarding.setInstitution(institution);

    Billing billing = new Billing();
    billing.setRecipientCode("UFD333");
    onboarding.setBilling(billing);

    User user = new User();
    user.setId("actual-user-id");
    user.setRole(PartyRole.MANAGER);
    onboarding.setUsers(List.of(user));

    return onboarding;
  }

  private static Onboarding createOnboardingForContractUpdateScenario() {
    Onboarding onboarding = createOnboardingForConflictScenario();
    onboarding.setContractUpdateRequired(true);
    onboarding.getInstitution().setOriginId("c_h282");
    onboarding.getInstitution().setDescription("Comune di Rieti");
    onboarding.getInstitution().setTaxCode("00100700574");
    return onboarding;
  }

  private static Onboarding createContractUpdateCompletionOnboarding(String id, String referenceOnboardingId,
                                                                     WorkflowType workflowType, OnboardingStatus status) {
    Onboarding onboarding = createOnboardingForConflictScenario();
    onboarding.setId(id);
    onboarding.setReferenceOnboardingId(referenceOnboardingId);
    onboarding.setWorkflowType(workflowType);
    onboarding.setStatus(status);
    onboarding.getInstitution().setOriginId("c_cu_complete");
    onboarding.getInstitution().setDescription("Comune Contract Update Complete");
    onboarding.getInstitution().setTaxCode("99999999999");
    onboarding.getUsers().get(0).setId("35a78332-d038-4bfa-8e85-2cba7f6b7bf7");
    return onboarding;
  }

  private static void seedContractUpdateDocument() {
    try (MongoClient client = MongoClients.create(
            ConfigProvider.getConfig().getValue("MONGODB_CONNECTION_STRING_AR", String.class))) {
      client.getDatabase(DOCUMENT_MS_DATABASE).getCollection("documents").insertOne(
              new Document("_id", UUID.randomUUID().toString())
                      .append("tenantId", TENANT_ID)
                      .append("type", "INSTITUTION")
                      .append("onboardingId", CONTRACT_UPDATE_PENDING_ID)
                      .append("rootOnboardingId", CONTRACT_UPDATE_REFERENCE_ID)
                      .append("productId", "prod-io")
                      .append("contractFilename", "contract-update.pdf")
                      .append("storageOrigin", "SYSTEM")
                      .append("createdAt", new Date()));
    }
  }

  private static Token createDummyToken() {
    Token token = new Token();
    token.setId(UUID.fromString("89ad7142-24bb-48ad-8504-9c9231137e85").toString());
    token.setTenantId(TENANT_ID);
    token.setProductId("prod-pagopa");
    token.setCreatedAt(LocalDateTime.now());
    return token;
  }

  private void mockMSCoreResponses() {
    InstitutionsResponse institutionsResponse = new InstitutionsResponse();
    institutionsResponse.setInstitutions(List.of());
    when(institutionApi.getInstitutionsUsingGET("83001010616", null, null, null, null, null))
            .thenReturn(Uni.createFrom().item(institutionsResponse));
    when(institutionApi.getInstitutionsUsingGET("00095990644", null, null, null, null, null))
            .thenReturn(Uni.createFrom().item(mockInstitutionsResponse("00095990644", "c_a489")));
    when(institutionApi.getInstitutionsUsingGET("00231830688", null, null, null, null, null))
            .thenReturn(Uni.createFrom().item(mockInstitutionsResponse("00231830688", "c_l186")));
  }

  private static InstitutionsResponse mockInstitutionsResponse(String taxCode, String ipaCode) {
    InstitutionsResponse institutionsResponse = new InstitutionsResponse();
    InstitutionResponse institutionResponse = new InstitutionResponse();
    institutionResponse.setId(UUID.randomUUID().toString());
    institutionResponse.setCity("Napoli");
    institutionResponse.setCounty("NA");
    institutionResponse.setCountry("IT");
    institutionResponse.setCreatedAt(OffsetDateTime.now());
    institutionResponse.setInstitutionType("PA");
    institutionResponse.setDescription("Comune di Atripalda");
    institutionResponse.setOrigin(Origin.IPA.name());
    institutionResponse.setOriginId(ipaCode);
    institutionResponse.setAddress("p. Municipio 1");
    institutionResponse.setDigitalAddress("comune.atripalda@legalmail.it");
    institutionResponse.setExternalId(taxCode);
    institutionResponse.setTaxCode(taxCode);
    OnboardedProductResponse onboardedProductResponse = new OnboardedProductResponse();
    onboardedProductResponse.setProductId("prod-io");
    institutionResponse.setOnboarding(List.of(onboardedProductResponse));
    GeoTaxonomies geoTaxonomies = new GeoTaxonomies();
    geoTaxonomies.setCode("ITA");
    geoTaxonomies.setDesc("ITALIA");
    institutionResponse.setGeographicTaxonomies(List.of(geoTaxonomies));
    institutionsResponse.setInstitutions(List.of(institutionResponse));
    return institutionsResponse;
  }
}
