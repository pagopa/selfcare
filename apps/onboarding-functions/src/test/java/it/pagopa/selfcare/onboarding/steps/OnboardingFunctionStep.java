package it.pagopa.selfcare.onboarding.steps;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;
import com.mongodb.client.model.Updates;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.quarkiverse.cucumber.CucumberOptions;
import io.quarkiverse.cucumber.CucumberQuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.RestAssured;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.service.FunctionInvocationLogger;
import it.pagopa.selfcare.onboarding.utils.JwtUtils;
import jakarta.inject.Inject;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@EqualsAndHashCode(callSuper = true)
@CucumberOptions(
        features = "src/test/resources/features",
        glue = {"it.pagopa.selfcare.onboarding"},
        plugin = {
                "html:target/cucumber-report/cucumber.html",
                "json:target/cucumber-report/cucumber.json"
        },
        tags = "@Onboarding")
@TestProfile(IntegrationFunctionProfile.class)
@Slf4j
@Data
@TestInstance(Lifecycle.PER_CLASS)
public class OnboardingFunctionStep extends CucumberQuarkusTest {

    private static final long STATUS_POLL_TIMEOUT_MS = 40_000L;
    private static final long STATUS_POLL_INTERVAL_MS = 1_000L;
    private static final long DURABLE_RETRY_TIMEOUT_MS = 120_000L;
    private static final String INTEGRATION_TEST_CALLER_ID = "m2m:onboarding-functions-it";
    static final String INTEGRATION_TEST_TENANT = "AR";
    private static final String MOCK_SERVER_URL = "http://localhost:1080";
    private static final String SERVICE_TOKEN_UID = "4ba2832d-9c4c-40f3-9126-e1c72905ef14";
    private static final Pattern JWT_PATTERN =
            Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final Map<String, Object> SERVICE_TOKEN_REQUEST =
            serviceTokenRequest("/token/service", INTEGRATION_TEST_TENANT);
    // M2M_TOKEN_ENDPOINT_PNPG: the PNPG M2M proxy is mocked on a dedicated path.
    private static final Map<String, Object> PNPG_SERVICE_TOKEN_REQUEST =
            serviceTokenRequest("/pnpg/token/service", "PNPG");
    // document-ms blob paths (document-ms.blob-storage.path-contracts / path-deleted)
    private static final String CONTRACTS_PATH = "parties/docs/";
    private static final String DELETED_CONTRACTS_PATH = "parties/deleted/";

    private ValidatableResponse validatableResponse;
    private static ObjectMapper objectMapper;
    private String onboardingId;
    private String authorizationHeader;
    private String tenantHeader;
    private String statusBeforeRequest;

    MongoClient mongoClient;
    MongoDatabase onboardingDatabase;
    MongoDatabase institutionDatabase;
    MongoDatabase userDatabase;

    private RequestSpecification request;
    private Response response;
    private Response durableStatus;
    private Onboarding onboarding;
    private Onboarding aggregateOnboarding;

    @Inject
    IntegrationOnboardingResources integrationOnboardingResources;

    @Inject
    IntegrationOperationUtils integrationOperationUtils;

    public static void main(String[] args) {
        runMain(OnboardingFunctionStep.class, args);
    }

    private static Map<String, Object> serviceTokenRequest(String path, String tenant) {
        return Map.of(
                "method", "POST",
                "path", path,
                "body", Map.of(
                        "type", "JSON",
                        "json", "{\"tenantId\":\"" + tenant + "\"}",
                        "matchType", "STRICT"));
    }

    @BeforeAll
    void setup() throws Exception {
        initDb();
        registerServiceTokenExpectation(SERVICE_TOKEN_REQUEST, INTEGRATION_TEST_TENANT, "api.dev.selfcare.pagopa.it");
        registerServiceTokenExpectation(PNPG_SERVICE_TOKEN_REQUEST, "PNPG", "pnpg.dev.selfcare.pagopa.it");
        log.debug("Init completed");
    }

    /**
     * Mocks the Auth M2M proxy of {@code tenant} on mock-server with a service token generated now
     * with the test key, so no token is stored in the repository.
     */
    private void registerServiceTokenExpectation(
            Map<String, Object> request, String tenant, String audience) throws Exception {
        Instant now = Instant.now();
        String token = JWT.create()
                .withHeader(Map.of("alg", "RS256", "typ", "JWT"))
                .withIssuer("PAGOPA")
                .withSubject(SERVICE_TOKEN_UID)
                .withClaim("uid", SERVICE_TOKEN_UID)
                .withClaim("name", "auth")
                .withClaim("client_id", "selfcare-m2m")
                .withClaim(TenantContext.TENANT_CLAIM, tenant)
                .withClaim("token_use", "service")
                .withAudience(audience)
                .withJWTId(UUID.randomUUID().toString())
                .withIssuedAt(now)
                .withExpiresAt(now.plus(Duration.ofDays(1)))
                .sign(Algorithm.RSA256(JwtUtils.getPrivateKey(
                        Files.readString(Path.of("src/test/resources/certs/sk-key.pem")))));
        registerMockExpectation(Map.of(
                "httpRequest", request,
                "httpResponse", Map.of(
                        "statusCode", 200,
                        "headers", Map.of("Content-Type", List.of("application/json")),
                        "body", Map.of("access_token", token, "token_type", "Bearer", "expires_in", 300))));
    }

    @Given("Auth returns 503 for the next service token request")
    public void failNextServiceTokenRequest() {
        registerMockExpectation(Map.of(
                "httpRequest", SERVICE_TOKEN_REQUEST,
                "httpResponse", Map.of("statusCode", 503),
                "priority", 1,
                "times", Map.of("remainingTimes", 1, "unlimited", false)));
    }

    private void registerMockExpectation(Map<String, Object> expectation) {
        given().baseUri(MOCK_SERVER_URL).basePath("")
                .contentType("application/json")
                .body(expectation)
                .put("/mockserver/expectation")
                .then()
                .statusCode(201);
    }

    @BeforeEach
    void resetRestAssured() {
        RestAssured.reset();
        authorizationHeader = "Bearer " + testBearerToken(INTEGRATION_TEST_TENANT);
        tenantHeader = INTEGRATION_TEST_TENANT;
        statusBeforeRequest = null;
    }

    private void initDb() {
        mongoClient = IntegrationFunctionProfile.getMongoClientConnection();
        onboardingDatabase = IntegrationFunctionProfile.getOnboardingDatabase(mongoClient);
        institutionDatabase = IntegrationFunctionProfile.getInstitutionDatabase(mongoClient);
        userDatabase = IntegrationFunctionProfile.getUserDatabase(mongoClient);

        Map<String, Institution> institutionTemplateMap =
                integrationOnboardingResources.getInstitutionTemplateMap();

        institutionTemplateMap.forEach(
                (key, institution) -> {
                    log.info("Persist {}", key);
                    integrationOperationUtils.persistInstitution(institutionDatabase, institution);
                });
    }

    @Given("Preparing the invocation of {string} HTTP call with onboardingId {string}")
    public void setupCall(String functionName, String onboardingId) throws IllegalStateException {
        authorizationHeader = "Bearer " + testBearerToken(INTEGRATION_TEST_TENANT);
        tenantHeader = INTEGRATION_TEST_TENANT;
        statusBeforeRequest = null;
        RestAssured.baseURI = "http://localhost:8090";
        RestAssured.basePath = String.format("/api/%s", functionName);

        integrationOperationUtils.useDataTenant(INTEGRATION_TEST_TENANT);
        onboarding = loadOnboarding(onboardingId);
        setOnboardingId(onboarding.getId());
    }

    @Given("Preparing the invocation of {string} HTTP call with onboardingId {string} for tenant {string}")
    public void setupCallForTenant(String functionName, String onboardingId, String tenant) {
        setupCallForTenant(functionName, tenant);
        statusBeforeRequest = null;
        integrationOperationUtils.useDataTenant(tenant);
        onboarding = loadOnboarding(onboardingId);
        setOnboardingId(onboarding.getId());
    }

    @Then("the onboarding is not present in the {string} database")
    public void verifyOnboardingNotPresent(String tenant) {
        assertNull(
                integrationOperationUtils.findIntoMongoOnboarding(getOnboardingId(), tenant),
                "Onboarding unexpectedly found in the database of tenant " + tenant);
    }

    @Then("the service token for tenant {string} has been requested to its M2M proxy")
    public void verifyServiceTokenRequested(String tenant) {
        Map<String, Object> request = "PNPG".equals(tenant) ? PNPG_SERVICE_TOKEN_REQUEST : SERVICE_TOKEN_REQUEST;
        given().baseUri(MOCK_SERVER_URL).basePath("")
                .contentType("application/json")
                .body(Map.of("httpRequest", request, "times", Map.of("atLeast", 1)))
                .put("/mockserver/verify")
                .then()
                .statusCode(202);
    }

    @Given("Preparing the invocation of {string} HTTP call for tenant {string}")
    public void setupCallForTenant(String functionName, String tenant) {
        authorizationHeader = "Bearer " + testBearerToken(tenant);
        tenantHeader = tenant;
        RestAssured.baseURI = "http://localhost:8090";
        RestAssured.basePath = String.format("/api/%s", functionName);
    }

    @Given("The onboarding {string} is present")
    public void ensureOnboardingIsPresent(String onboardingId) {
        loadOnboarding(onboardingId);
    }

    private Onboarding loadOnboarding(String onboardingId) {
        Onboarding current = integrationOperationUtils.findIntoMongoOnboarding(onboardingId);

        if (Objects.isNull(current)) {
            current = integrationOnboardingResources.getOnboardingJsonTemplate(onboardingId);

            if (!Objects.isNull(current)) {
                if (current.getTenantId() == null || current.getTenantId().isBlank()) {
                    current.setTenantId(tenantHeader == null ? INTEGRATION_TEST_TENANT : tenantHeader);
                }
                integrationOperationUtils.persistIntoMongo(current);
            } else {
                throw new IllegalStateException("Errore nel caricamento del json di test per " + onboardingId);
            }
        }
        return current;
    }

    @Then("the contract document of the onboarding has rootOnboardingId {string}")
    public void verifyContractRootOnboardingId(String rootOnboardingId) {
        Document contract = findContractDocument(getOnboardingId());
        assertEquals(rootOnboardingId, contract.getString("rootOnboardingId"));
    }

    @Then("the contract document of the onboarding is created")
    public void verifyContractCreated() {
        assertNotNull(findContractDocument(getOnboardingId()).getString("contractFilename"), "Contract filename not set");
    }

    // The contract generated by BuildContract is marked as signed, so that a later deletion has a real blob to move
    @Given("the signed contract of the onboarding is uploaded")
    public void uploadSignedContract() {
        Document contract = findContractDocument(getOnboardingId());
        String contractPath = CONTRACTS_PATH + getOnboardingId() + "/" + contract.getString("contractFilename");
        contractDocumentsCollection().updateOne(contractDocumentFilter(getOnboardingId()), Updates.set("contractSigned", contractPath));
    }

    @Then("the onboarding {string} has status {string}")
    public void verifyOnboardingStatus(String onboardingId, String status) throws InterruptedException {
        waitForStatus(onboardingId, status);
    }

    @Given("the aggregate with taxCode {string} already has an active delegation")
    public void seedActiveDelegation(String taxCode) {
        Institution aggregate = integrationOnboardingResources.getInstitutionJsonTemplate(taxCode);
        assertNotNull(aggregate, "Institution not found for taxCode " + taxCode);
        Document delegation = new Document("_id", aggregate.getId())
                .append("tenantId", INTEGRATION_TEST_TENANT)
                .append("from", aggregate.getId())
                .append("fromTaxCode", taxCode)
                .append("fromType", aggregate.getInstitutionType().name())
                .append("institutionFromName", aggregate.getDescription())
                .append("to", onboarding.getInstitution().getId())
                .append("toTaxCode", onboarding.getInstitution().getTaxCode())
                .append("toType", onboarding.getInstitution().getInstitutionType().name())
                .append("institutionToName", onboarding.getInstitution().getDescription())
                .append("productId", onboarding.getProductId())
                .append("type", "EA")
                .append("status", "ACTIVE");
        institutionDelegationsCollection().replaceOne(
                Filters.eq("_id", aggregate.getId()), delegation, new ReplaceOptions().upsert(true));
    }

    @Then("the aggregate onboarding with taxCode {string} has status {string}")
    public void verifyAggregateOnboardingStatus(String taxCode, String status) {
        Onboarding aggregate = findAggregateOnboarding(taxCode);
        assertNotNull(aggregate, "Aggregate onboarding not found for taxCode " + taxCode);
        assertEquals(WorkflowType.CONFIRMATION_AGGREGATE, aggregate.getWorkflowType());
        assertEquals(OnboardingStatus.valueOf(status), aggregate.getStatus());
        aggregateOnboarding = aggregate;
    }

    @Then("there is an active delegation from the aggregate to the aggregator")
    public void verifyAggregateDelegation() {
        Onboarding aggregate = onboarding.getWorkflowType() == WorkflowType.CONFIRMATION_AGGREGATE
                ? onboarding : aggregateOnboarding;
        assertNotNull(aggregate, "Aggregate onboarding not found");
        Document delegation = institutionDelegationsCollection()
                .find(Filters.and(
                        Filters.eq("from", aggregate.getInstitution().getId()),
                        Filters.eq("to", aggregate.getAggregator().getId()),
                        Filters.eq("productId", aggregate.getProductId()),
                        Filters.eq("type", "EA"),
                        Filters.eq("status", "ACTIVE")))
                .first();
        assertNotNull(delegation, "Active delegation not found for aggregate onboarding " + aggregate.getId());
    }

    @Then("the institution {string} has an active onboarding for the product")
    public void verifyInstitutionOnboarding(String institutionId) {
        assertEquals(institutionId, onboarding.getInstitution().getId());
        Document institution = IntegrationFunctionProfile.getInstitutionDatabase(mongoConnection())
                .getCollection("Institution")
                .find(Filters.and(
                        Filters.eq("_id", institutionId),
                        Filters.eq("tenantId", INTEGRATION_TEST_TENANT),
                        Filters.elemMatch("onboarding", Filters.and(
                                Filters.eq("productId", onboarding.getProductId()),
                                Filters.eq("tokenId", onboarding.getId()),
                                Filters.eq("status", "ACTIVE")))))
                .first();
        assertNotNull(institution, "Active product onboarding not found for institution " + institutionId);
    }

    @Given("the institution {string} has an active {string} onboarding for product {string} with token {string}")
    public void seedActiveInstitutionOnboarding(String institutionId, String institutionType, String productId, String tokenId) {
        loadOnboarding(tokenId);
        Document institutionOnboarding = new Document("productId", productId)
                .append("tokenId", tokenId)
                .append("status", "ACTIVE")
                .append("institutionType", institutionType)
                .append("createdAt", "2025-05-13T12:37:49.054Z");
        Bson institutionFilter = Filters.and(Filters.eq("_id", institutionId), Filters.eq("tenantId", INTEGRATION_TEST_TENANT));
        institutionCollection().updateOne(institutionFilter, Updates.pull("onboarding", new Document("tokenId", tokenId)));
        long matched = institutionCollection()
                .updateOne(institutionFilter, Updates.push("onboarding", institutionOnboarding))
                .getMatchedCount();
        assertEquals(1, matched, "Institution not found: " + institutionId);
    }

    @Then("the institution {string} has active onboardings for product {string} with institution types {string}")
    public void verifyInstitutionOnboardingTypes(String institutionId, String productId, String institutionTypes) {
        Document institution = institutionCollection()
                .find(Filters.and(Filters.eq("_id", institutionId), Filters.eq("tenantId", INTEGRATION_TEST_TENANT)))
                .first();
        assertNotNull(institution, "Institution not found: " + institutionId);
        List<String> activeTypes = institution.getList("onboarding", Document.class, List.of()).stream()
                .filter(current -> productId.equals(current.getString("productId")))
                .filter(current -> "ACTIVE".equals(current.getString("status")))
                .map(current -> current.getString("institutionType"))
                .sorted()
                .toList();
        assertEquals(Arrays.stream(institutionTypes.split(",")).map(String::trim).sorted().toList(), activeTypes,
                "Unexpected active onboardings for product " + productId);
    }

    private MongoCollection<Document> institutionCollection() {
        return IntegrationFunctionProfile.getInstitutionDatabase(mongoConnection()).getCollection("Institution");
    }

    @Then("the aggregate user is active for the product")
    public void verifyAggregateUser() {
        Document user = IntegrationFunctionProfile.getUserDatabase(mongoConnection())
                .getCollection("userInstitutions")
                .find(Filters.and(
                        Filters.eq("institutionId", onboarding.getInstitution().getId()),
                        Filters.eq("userId", onboarding.getUsers().get(0).getId()),
                        Filters.elemMatch("products", Filters.and(
                                Filters.eq("productId", onboarding.getProductId()),
                                Filters.eq("tokenId", onboarding.getId()),
                                Filters.eq("status", "ACTIVE"),
                                Filters.eq("role", "MANAGER"),
                                Filters.eq("productRole", onboarding.getUsers().get(0).getProductRole()),
                                Filters.eq("toAddOnAggregates", false)))))
                .first();
        assertNotNull(user, "Active aggregate user not found");
    }

    @Then("the aggregate has no users")
    public void verifyAggregateHasNoUsers() {
        long count = IntegrationFunctionProfile.getUserDatabase(mongoConnection())
                .getCollection("userInstitutions")
                .countDocuments(Filters.eq("institutionId", onboarding.getInstitution().getId()));
        assertEquals(0, count, "Unexpected users for aggregate " + onboarding.getInstitution().getId());
    }

    @Then("the aggregate with taxCode {string} has no new onboarding or delegation")
    public void verifyExistingDelegationIsPreserved(String taxCode) {
        assertNull(findAggregateOnboarding(taxCode), "Unexpected onboarding for aggregate " + taxCode);
        long count = institutionDelegationsCollection().countDocuments(Filters.and(
                Filters.eq("tenantId", INTEGRATION_TEST_TENANT),
                Filters.eq("fromTaxCode", taxCode),
                Filters.eq("to", onboarding.getInstitution().getId()),
                Filters.eq("productId", onboarding.getProductId()),
                Filters.eq("status", "ACTIVE")));
        assertEquals(1, count, "Expected exactly one active delegation for aggregate " + taxCode);
    }

    @Then("the onboarding has an activation date")
    public void verifyActivationDate() {
        assertNotNull(onboarding.getActivatedAt(), "Onboarding activation date was not set");
    }

    @Then("the aggregator user is active for aggregates")
    public void verifyAggregatorUser() {
        Document user = IntegrationFunctionProfile.getUserDatabase(mongoConnection())
                .getCollection("userInstitutions")
                .find(Filters.and(
                        Filters.eq("institutionId", onboarding.getInstitution().getId()),
                        Filters.eq("userId", onboarding.getUsers().get(0).getId()),
                        Filters.elemMatch("products", Filters.and(
                                Filters.eq("productId", onboarding.getProductId()),
                                Filters.eq("status", "ACTIVE"),
                                Filters.eq("role", "MANAGER"),
                                Filters.eq("toAddOnAggregates", true)))))
                .first();
        assertNotNull(user, "Active aggregator user not found");
    }

    private Onboarding findAggregateOnboarding(String taxCode) {
        return integrationOperationUtils.findAggregateOnboarding(getOnboardingId(), taxCode);
    }

    private MongoCollection<Document> institutionDelegationsCollection() {
        return IntegrationFunctionProfile.getInstitutionDatabase(mongoConnection()).getCollection("Delegations");
    }

    private MongoClient mongoConnection() {
        if (mongoClient == null) {
            mongoClient = IntegrationFunctionProfile.getMongoClientConnection();
        }
        return mongoClient;
    }

    @Then("the contract of the onboarding {string} has been moved to the deleted storage")
    public void verifyContractDeleted(String onboardingId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + STATUS_POLL_TIMEOUT_MS;
        String contractSigned = null;
        while (System.currentTimeMillis() < deadline) {
            contractSigned = findContractDocument(onboardingId).getString("contractSigned");
            if (contractSigned != null && contractSigned.startsWith(DELETED_CONTRACTS_PATH)) {
                return;
            }
            Thread.sleep(STATUS_POLL_INTERVAL_MS);
        }
        assertTrue(contractSigned != null && contractSigned.startsWith(DELETED_CONTRACTS_PATH),
                "Contract of onboarding " + onboardingId + " not moved to deleted storage, contractSigned=" + contractSigned);
    }

    @Then("the referenced onboarding {string} is aligned with the completed contract update")
    public void verifyReferencedOnboardingAligned(String referenceOnboardingId) {
        Onboarding contractUpdate = integrationOperationUtils.findIntoMongoOnboarding(getOnboardingId());
        Onboarding adhesion = integrationOperationUtils.findIntoMongoOnboarding(referenceOnboardingId);
        assertNotNull(contractUpdate.getActivatedAt(), "Contract update activatedAt not set");
        assertEquals(Boolean.FALSE, adhesion.getContractUpdateRequired());
        assertEquals(contractUpdate.getActivatedAt(), adhesion.getUpdatedAt());
        assertNotNull(adhesion.getContractUpdateRequiredAt(), "contractUpdateRequiredAt must be preserved");
        assertEquals(OnboardingStatus.COMPLETED, adhesion.getStatus());
    }

    private Document findContractDocument(String onboardingId) {
        Document contract = contractDocumentsCollection().find(contractDocumentFilter(onboardingId)).first();
        assertNotNull(contract, "Contract document not found for onboarding " + onboardingId);
        return contract;
    }

    private MongoCollection<Document> contractDocumentsCollection() {
        return IntegrationFunctionProfile.getDocumentDatabase(mongoConnection()).getCollection("documents");
    }

    private static Bson contractDocumentFilter(String onboardingId) {
        return Filters.and(Filters.eq("onboardingId", onboardingId), Filters.eq("type", "INSTITUTION"));
    }

    @Given("the request has no Authorization header")
    public void removeAuthorizationHeader() {
        authorizationHeader = null;
        rememberOnboardingStatus();
    }

    @Given("the request has a malformed bearer token")
    public void useMalformedBearerToken() {
        authorizationHeader = "Bearer malformed-test-token";
        rememberOnboardingStatus();
    }

    @Given("the request token belongs to tenant {string}")
    public void useTokenForTenant(String tenant) {
        authorizationHeader = "Bearer " + testBearerToken(tenant);
        rememberOnboardingStatus();
    }

    @Given("the request token has no tenant_id claim")
    public void useTokenWithoutTenantClaim() {
        authorizationHeader = "Bearer " + testBearerToken(null);
        rememberOnboardingStatus();
    }

    @Given("the request has no tenant header")
    public void removeTenantHeader() {
        tenantHeader = null;
        rememberOnboardingStatus();
    }

    @Given("the request tenant header is {string}")
    public void useTenantHeader(String tenant) {
        tenantHeader = tenant;
        rememberOnboardingStatus();
    }

    private static String testBearerToken(String tenant) {
        Map<String, String> payload = new HashMap<>(IntegrationFunctionProfile.buildJwtPayload());
        if (tenant == null) {
            payload.remove(TenantContext.TENANT_CLAIM);
        } else {
            payload.put(TenantContext.TENANT_CLAIM, tenant);
        }
        payload.put("uid", "fake-onboarding-functions-it-user");
        payload.put("fiscal_number", "FAKE-FISCAL-NUMBER");
        payload.put("name", "Test");
        payload.put("family_name", "User");
        return Objects.requireNonNull(
                it.pagopa.selfcare.onboarding.utils.JwtUtils.generateToken(
                        it.pagopa.selfcare.onboarding.utils.JwtData.builder()
                                .username("fake-user")
                                .password("fake-password")
                                .jwtHeader(IntegrationFunctionProfile.buildJwtHeader())
                                .jwtPayload(payload)
                                .build()),
                "Unable to generate the integration test JWT");
    }

    private void rememberOnboardingStatus() {
        if (getOnboardingId() == null) {
            statusBeforeRequest = null;
            return;
        }
        Onboarding current = integrationOperationUtils.findIntoMongoOnboarding(getOnboardingId());
        statusBeforeRequest = current == null || current.getStatus() == null
                ? null
                : current.getStatus().name();
    }

    @When("I send a GET request with given onboardingId")
    public void sendPostRequest() {
        RequestSpecification requestSpecification =
                given()
                        .log()
                        .all()
                        .header(FunctionInvocationLogger.USER_ID_HEADER, INTEGRATION_TEST_CALLER_ID);
        if (tenantHeader != null) {
            requestSpecification.header(TenantContext.TENANT_HEADER, tenantHeader);
        }
        if (authorizationHeader != null) {
            requestSpecification.header("Authorization", authorizationHeader);
        }

        response = requestSpecification
                .queryParam("onboardingId", getOnboardingId())
                .when()
                .get()
                .then()
                .log()
                .all()
                .extract()
                .response();
    }

    @When("I send a POST request with a valid JSON body")
    public void sendPostRequestWithJsonBody() {
        RequestSpecification requestSpecification =
                given()
                        .header(FunctionInvocationLogger.USER_ID_HEADER, INTEGRATION_TEST_CALLER_ID)
                        .header(TenantContext.TENANT_HEADER, tenantHeader)
                        .header("Authorization", authorizationHeader)
                        .contentType("application/json")
                        .body("{}");

        response =
                requestSpecification
                        .when()
                        .post()
                        .then()
                        .extract()
                        .response();
    }

    @Then("the response should have status code {int}")
    public void verifyStatusCode(int expectedStatusCode) {
        assertEquals(expectedStatusCode, response.getStatusCode(), "Status code non corrispondente");
    }

    @Then("the orchestration completes after retrying {string}")
    public void verifyDurableRetry(String activityName) throws InterruptedException {
        String statusUrl = response.jsonPath().getString("statusQueryGetUri");
        assertNotNull(statusUrl, "Durable status URL missing");
        long deadline = System.currentTimeMillis() + DURABLE_RETRY_TIMEOUT_MS;
        String runtimeStatus = null;
        do {
            durableStatus = given().basePath("")
                    .queryParam("showInput", true)
                    .queryParam("showHistory", true)
                    .queryParam("showHistoryOutput", true)
                    .get(URI.create(statusUrl));
            int statusCode = durableStatus.statusCode();
            if (statusCode == 200 || statusCode == 202) {
                runtimeStatus = durableStatus.jsonPath().getString("runtimeStatus");
                if (!"Pending".equals(runtimeStatus) && !"Running".equals(runtimeStatus)) {
                    break;
                }
            } else {
                assertEquals(404, statusCode, "Unexpected Durable status response");
            }
            Thread.sleep(STATUS_POLL_INTERVAL_MS);
        } while (System.currentTimeMillis() < deadline);
        assertEquals("Completed", runtimeStatus, "Unexpected Durable orchestration status");

        List<Map<String, Object>> events = durableStatus.jsonPath().getList("historyEvents");
        assertNotNull(events, "Durable history missing");
        boolean failed = false;
        for (Map<String, Object> event : events) {
            if (activityName.equals(event.get("FunctionName"))) {
                if ("TaskFailed".equals(event.get("EventType"))
                        && Objects.toString(event.get("FailureDetails"), "")
                            .contains("M2M token endpoint returned HTTP 503")) {
                    failed = true;
                } else if (failed && "TaskCompleted".equals(event.get("EventType"))) {
                    return;
                }
            }
        }
        fail("Expected " + activityName + " to fail with Auth 503 and then succeed");
    }

    @Then("the Durable input, output and history contain no JWT")
    public void verifyDurablePayloadsContainNoJwt() {
        Map<String, Object> payload = durableStatus.jsonPath().getMap("$");
        assertTrue(Objects.toString(payload.get("input"), "").contains(onboardingId), "Durable input missing");
        assertTrue(payload.containsKey("output"), "Durable output missing");
        List<Map<String, Object>> events = durableStatus.jsonPath().getList("historyEvents");
        assertTrue(events.stream().anyMatch(event -> "GetOnboarding".equals(event.get("FunctionName"))
                && "TaskCompleted".equals(event.get("EventType")) && event.get("Result") != null),
                "Durable activity outputs missing");
        assertFalse(JWT_PATTERN.matcher(durableStatus.asString()).find(), "JWT found in Durable data");
    }

    @Then("the response header {string} should be {string}")
    public void verifyResponseHeader(String header, String expectedValue) {
        assertEquals(expectedValue, response.getHeader(header));
    }

    @Then("the onboarding status should not change")
    public void verifyOnboardingStatusDidNotChange() throws InterruptedException {
        Thread.sleep(1_000L);
        Onboarding current = integrationOperationUtils.findIntoMongoOnboarding(getOnboardingId());
        String currentStatus = current == null || current.getStatus() == null
                ? null
                : current.getStatus().name();
        assertEquals(statusBeforeRequest, currentStatus, "Rejected request produced an onboarding side effect");
    }

    @Then("the answer should contain {string}")
    public void verifyResponseBody(String expectedResponse) {
        List<String> expectedValue = List.of(expectedResponse.split(","));

        response
                .then()
                .assertThat()
                .body("$", allOf(expectedValue.stream().map(key -> hasKey(key)).toArray(Matcher[]::new)));
    }

    @Then("there is a document for onboarding with status {string}")
    public void theResponseShouldHaveFieldWithValue(String status) throws InterruptedException {
        onboarding = waitForStatus(getOnboardingId(), status);
    }

    private Onboarding waitForStatus(String onboardingId, String status) throws InterruptedException {
        long deadline = System.currentTimeMillis() + STATUS_POLL_TIMEOUT_MS;

        while (System.currentTimeMillis() < deadline) {
            Onboarding current = integrationOperationUtils.findIntoMongoOnboarding(onboardingId);

            if (Objects.nonNull(current)
                    && Objects.nonNull(current.getStatus())
                    && status.equals(current.getStatus().name())) {
                return current;
            }

            Thread.sleep(STATUS_POLL_INTERVAL_MS);
        }

        Onboarding current = integrationOperationUtils.findIntoMongoOnboarding(onboardingId);
        assertTrue(Objects.nonNull(current), "Onboarding not found after polling timeout");
        assertTrue(Objects.nonNull(current.getStatus()), "Onboarding status is null after polling timeout");
        assertEquals(status, current.getStatus().name());
        return current;
    }

    @AfterAll
    void afterAll() {
        //onboardingDatabase.drop();
        //institutionDatabase.drop();
        //userDatabase.drop();
        log.info("Test terminated!");
    }
}
