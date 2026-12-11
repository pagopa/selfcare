package it.pagopa.selfcare.contractscrm.client.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.openapi.quarkus.onboarding_ms_json.api.OnboardingControllerApi;

@QuarkusTest
@TestProfile(MachineTokenProviderTest.Profile.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MachineTokenProviderTest {

  private static final String PORT_PROPERTY = "test.contracts-crm.auth-port";
  private static final AtomicInteger authStatus = new AtomicInteger(503);
  private static final List<String> tokenRequests = new CopyOnWriteArrayList<>();
  private static final List<Map<String, List<String>>> onboardingRequests =
      new CopyOnWriteArrayList<>();
  private static volatile String authResponse;
  private static HttpServer server;

  @Inject @RestClient OnboardingControllerApi onboardingApi;

  @BeforeAll
  static void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", port()), 0);
    server.createContext("/token/service", exchange -> {
      if (!"POST".equals(exchange.getRequestMethod())) {
        respond(exchange, 405, "{}");
        return;
      }
      tokenRequests.add(
          new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      respond(exchange, authStatus.get(), authResponse);
    });
    server.createContext("/v1/onboarding", exchange -> {
      onboardingRequests.add(Map.copyOf(exchange.getRequestHeaders()));
      respond(exchange, 200, "{\"items\":[]}");
    });
    server.start();
  }

  @AfterAll
  static void stopServer() {
    if (server != null) {
      server.stop(0);
    }
    System.clearProperty(PORT_PROPERTY);
  }

  @Test
  @Order(1)
  void authUnavailable_failsWithoutCallingOnboarding() {
    authStatus.set(503);
    authResponse = "{}";

    assertThrows(RuntimeException.class, this::callOnboarding);

    assertEquals(List.of("{\"tenantId\":\"PNPG\"}"), tokenRequests);
    assertTrue(onboardingRequests.isEmpty());
  }

  @Test
  @Order(2)
  void invalidTokenResponse_failsWithoutCallingOnboarding() {
    authStatus.set(200);
    authResponse = "{\"access_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}";
    tokenRequests.clear();

    assertThrows(RuntimeException.class, this::callOnboarding);

    assertEquals(List.of("{\"tenantId\":\"PNPG\"}"), tokenRequests);
    assertTrue(onboardingRequests.isEmpty());
  }

  @Test
  @Order(3)
  void onboardingCalls_useAuthSessionTokenAndCacheItForTheConfiguredTenant() {
    authResponse =
        "{\"access_token\":\"session-from-auth\",\"token_type\":\"Bearer\",\"expires_in\":300}";
    tokenRequests.clear();

    callOnboarding();
    callOnboarding();

    assertEquals(List.of("{\"tenantId\":\"PNPG\"}"), tokenRequests);
    assertEquals(2, onboardingRequests.size());
    for (Map<String, List<String>> headers : onboardingRequests) {
      assertEquals(List.of("Bearer session-from-auth"), headers.get("Authorization"));
      assertEquals(List.of("PNPG"), headers.get("X-tenant-id"));
    }
  }

  private void callOnboarding() {
    onboardingApi.getOnboardingWithFilter(
        null, "institution-id", null, null, "prod-pagopa", null, null,
        null, null, null, null, null, null, null)
        .await().atMost(Duration.ofSeconds(10));
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  // The Quarkus profile and test are loaded by different classloaders.
  static int port() {
    return Integer.parseInt(System.getProperties().computeIfAbsent(
        PORT_PROPERTY, key -> {
          try (ServerSocket socket = new ServerSocket(0)) {
            return String.valueOf(socket.getLocalPort());
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }).toString());
  }

  public static class Profile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      String baseUrl = "http://127.0.0.1:" + port();
      return Map.of(
          "contracts-crm.tenant-id", "PNPG",
          "%test.selfcare.m2m.enabled", "true",
          "%test.selfcare.m2m.endpoint", baseUrl + "/token/service",
          "selfcare.m2m.allow-insecure-http", "true",
          "quarkus.rest-client.\"org.openapi.quarkus.onboarding_ms_json.api.OnboardingControllerApi\".url",
          baseUrl);
    }
  }
}
