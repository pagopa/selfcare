package it.pagopa.selfcare.onboarding.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import io.quarkus.test.mongodb.MongoTestResource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;

/** Embedded MongoDB of both tenants, on a free port so that it never meets a local instance. */
public class TenantMongoTestResource implements QuarkusTestResourceLifecycleManager {

  private final MongoTestResource delegate = new MongoTestResource();

  @Override
  public Map<String, String> start() {
    String port = String.valueOf(freePort());
    delegate.init(Map.of("port", port));
    Map<String, String> config = new HashMap<>(delegate.start());
    String connectionString = "mongodb://127.0.0.1:" + port;
    config.put("MONGODB_CONNECTION_STRING_AR", connectionString);
    config.put("MONGODB_CONNECTION_STRING_PNPG", connectionString);
    return config;
  }

  @Override
  public void stop() {
    delegate.stop();
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }
}
