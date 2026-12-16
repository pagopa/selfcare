package it.pagopa.selfcare.onboarding.steps;

import com.mongodb.ConnectionString;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import io.quarkus.test.junit.QuarkusTestProfile;
import it.pagopa.selfcare.onboarding.util.JwtData;
import it.pagopa.selfcare.onboarding.util.JwtUtils;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.ConfigProvider;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

@Slf4j
@NoArgsConstructor
public class IntegrationProfile implements QuarkusTestProfile {

  @Override
  public String getConfigProfile() {
    return "integrationProfile";
  }

  @Override
  public Map<String, String> getConfigOverrides() {
    return Map.of(
        "mp.jwt.verify.publickey",
        getPublicKey(),
        "tenant.enforcement.enabled",
        "true",
        "custom.jwt-token-test", tokenForTenant("AR"),
        "custom.jwt-token-test-pnpg", tokenForTenant("PNPG"),
        // Same mock-server through another host: proves PNPG calls use the PNPG product-ms URL.
        "onboarding-ms.services.product-ms.url.pnpg", PNPG_PRODUCT_MS_URL);
  }

  public static final String PNPG_PRODUCT_MS_URL = "http://127.0.0.1:1080";

  public static String tokenForTenant(String tenantId) {
    return tokenForTenant(tenantId, "SPID");
  }

  public static String tokenForTenant(String tenantId, String issuer) {
    Map<String, String> payload = buildJwtPayload();
    payload.put("tenant_id", tenantId);
    payload.put("iss", issuer);
    return Objects.requireNonNull(
            JwtUtils.generateToken(
                JwtData.builder()
                    .username("fake-user")
                    .password("fake-password")
                    .jwtHeader(buildJwtHeader())
                    .jwtPayload(payload)
                    .build()));
  }

  private String getPublicKey() {
    File file = new File("src/test/resources/certs/pk-key.pub");
    String key = StringUtils.EMPTY;
    try {
      key = new String(Files.readAllBytes(file.toPath()));
    } catch (IOException e) {
      log.error("Exception reading file", e);
    }
    return key;
  }

  public static Map<String, Object> buildJwtHeader() {
    Map<String, Object> jwtHeader = new HashMap<>();
    jwtHeader.put("alg", "RS256");
    jwtHeader.put("typ", "JWT");
    jwtHeader.put("kid", "jwt_test_kid");
    return jwtHeader;
  }

  public static Map<String, String> buildJwtPayload() {
    Map<String, String> jwtPayload = new HashMap<>();
    jwtPayload.put("family_name", "User");
    jwtPayload.put("fiscal_number", "FAKE-FISCAL-NUMBER");
    jwtPayload.put("name", "Test");
    jwtPayload.put("spid_level", "https://www.spid.gov.it/SpidL2");
    jwtPayload.put("from_aa", "false");
    jwtPayload.put("uid", "fake-onboarding-ms-it-user");
    jwtPayload.put("level", "L2");
    jwtPayload.put("aud", "api.dev.selfcare.pagopa.it");
    jwtPayload.put("iss", "SPID");
    jwtPayload.put("jti", "fake-onboarding-ms-it-jti");
    jwtPayload.put("tenant_id", "AR");
    return jwtPayload;
  }

  public static MongoDatabase getMongoClientConnection() {
    ConnectionString connectionString =
        new ConnectionString(
        ConfigProvider.getConfig().getValue("MONGODB_CONNECTION_STRING_AR", String.class));
    MongoClient mongoClient = MongoClients.create(connectionString);
    return mongoClient.getDatabase("dummyOnboarding");
  }
}
