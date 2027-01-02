package it.pagopa.selfcare.onboarding.worker.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.testcontainers.containers.GenericContainer;

/** MongoDB of both tenants on a free port, and the settings that a deployment would provide. */
public class MongoTestResource implements QuarkusTestResourceLifecycleManager {

  private final GenericContainer<?> mongo =
      new GenericContainer<>("mongo:7.0").withExposedPorts(27017);

  @Override
  public Map<String, String> start() {
    mongo.start();
    String connectionString =
        "mongodb://%s:%d".formatted(mongo.getHost(), mongo.getMappedPort(27017));
    Map<String, String> settings = new HashMap<>();
    load("worker-test.properties")
        .forEach((name, value) -> settings.put(name.toString(), value.toString()));
    settings.put("MONGODB_CONNECTION_URI", connectionString);
    settings.put("MONGODB_CONNECTION_STRING_AR", connectionString);
    settings.put("MONGODB_CONNECTION_STRING_PNPG", connectionString);
    return settings;
  }

  @Override
  public void stop() {
    mongo.stop();
  }

  private static Properties load(String resource) {
    Properties properties = new Properties();
    try (InputStream stream =
        MongoTestResource.class.getClassLoader().getResourceAsStream(resource)) {
      properties.load(stream);
      return properties;
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }
}
