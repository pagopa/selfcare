package it.pagopa.selfcare.contractscrm.cucumber;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;

public class DelegationTestResource implements QuarkusTestResourceLifecycleManager {
  private final GenericContainer<?> mongo = new GenericContainer<>("mongo:7.0").withExposedPorts(27017);
  private final WireMockServer http = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort());

  @Override
  public Map<String, String> start() {
    mongo.start();
    http.start();
    String base = http.baseUrl();
    return Map.of(
        "quarkus.mongodb.connection-string", "mongodb://" + mongo.getHost() + ":" + mongo.getMappedPort(27017),
        "quarkus.mongodb.database", "contractsCrmCucumber",
        "%test.selfcare.m2m.enabled", "true",
        "%test.selfcare.m2m.endpoint", base + "/token/service",
        "selfcare.m2m.allow-insecure-http", "true",
        "ONBOARDING_URL", base,
        "WEBHOOK_URL", base,
        "quarkus.rest-client.event-hub.url", base + "/sc-contractscrmdelegations",
        "test.stub-port", Integer.toString(http.port()));
  }

  @Override
  public void stop() {
    try {
      http.stop();
    } finally {
      mongo.stop();
    }
  }
}
