package it.pagopa.selfcare.document.integrationTest;

import io.quarkus.test.junit.QuarkusTestProfile;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

@Slf4j
@NoArgsConstructor
public class IntegrationProfile implements QuarkusTestProfile {

  @Override
  public Map<String, String> getConfigOverrides() {
    return Map.of(
        "mp.jwt.verify.publickey", getPublicKey(),
        "tenant.enforcement.enabled", "true",
        "tenant.supported-tenants", "AR,PNPG",
        "selfcare.tenant.strict-data-isolation", "true",
        "tenant.registry.json", tenantRegistry());
  }

  // AR and PNPG share the local Mongo/Azurite instances but use distinct databases and containers.
  private static String tenantRegistry() {
    return "{" + tenant("AR", "selcDocument", "sc-d-documents-blob", "sc-d-usrattach-blob") + ","
        + tenant("PNPG", "selcDocumentPnpg", "sc-d-pnpg-documents-blob", "sc-d-pnpg-usrattach-blob")
        + "}";
  }

  private static String tenant(String id, String database, String contracts, String attachments) {
    return ("\"%1$s\":{\"mongo\":{\"account\":\"cosmos-%1$s\",\"database\":\"%2$s\","
        + "\"connectionStringEnvVar\":\"MONGODB_CONNECTION_STRING_AR\"},"
        + "\"jwt\":{\"publicKeyEnvVar\":\"JWT_PUBLIC_KEY_%1$s\"},"
        + "\"signature\":{\"source\":\"disabled\",\"signer\":\"PagoPA S.p.A.\"},"
        + "\"storages\":{" + storage("contracts", contracts) + "," + storage("user-attachments", attachments) + "}}")
        .formatted(id, database);
  }

  private static String storage(String key, String container) {
    return "\"" + key + "\":{\"account\":\"devstoreaccount1\",\"container\":\"" + container + "\","
        + "\"pathPrefix\":\"\",\"authentication\":{\"type\":\"CONNECTION_STRING\","
        + "\"connectionStringEnvVar\":\"AZURITE_CONNECTION_STRING_AR\"}}";
  }

  private String getPublicKey() {
    File file = new File("src/test/resources/certs/pk-key.pub");
    String key = StringUtils.EMPTY;
    try {
      key = Files.readString(file.toPath());
    } catch (IOException e) {
      log.error("Exception reading file", e);
    }
    return key;
  }
}
