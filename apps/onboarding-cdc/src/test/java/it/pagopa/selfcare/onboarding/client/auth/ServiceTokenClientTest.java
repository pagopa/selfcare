package it.pagopa.selfcare.onboarding.client.auth;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.mongodb.MongoTestResource;
import it.pagopa.selfcare.onboarding.event.NotificationService;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.event.entity.Onboarding;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Calls onboarding-functions through the real generated client against a local server that plays
 * both Auth's M2M listener and the Function. The cached token makes the outage case run first.
 */
@QuarkusTest
@TestProfile(ServiceTokenClientTest.Profile.class)
@QuarkusTestResource(value = MongoTestResource.class, restrictToAnnotatedClass = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ServiceTokenClientTest {


    private static HttpServer server;
    private static final AtomicInteger authStatus = new AtomicInteger();
    private static final List<String> tokenRequests = new CopyOnWriteArrayList<>();
    private static final List<Map<String, List<String>>> functionRequests = new CopyOnWriteArrayList<>();

    @Inject
    NotificationService notificationService;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port()), 0);
        server.createContext("/token/service", exchange -> {
            tokenRequests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, authStatus.get(),
                    "{\"access_token\":\"service-token\",\"token_type\":\"Bearer\",\"expires_in\":300}");
        });
        server.createContext("/api/Notification", exchange -> {
            functionRequests.add(Map.copyOf(exchange.getRequestHeaders()));
            respond(exchange, 200, "{}");
        });
        server.start();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    @Order(1)
    void authUnavailableFailsTheCallWithoutReachingFunctions() {
        authStatus.set(503);

        assertThrows(RuntimeException.class,
                () -> notificationService.invokeNotificationApi(completedOnboarding()).await().indefinitely());

        assertTrue(tokenRequests.size() > 1, "the token acquisition must be retried");
        assertTrue(functionRequests.isEmpty());
    }

    @Test
    @Order(2)
    void callCarriesServiceTokenDeploymentTenantAndFunctionKey() {
        authStatus.set(200);
        tokenRequests.clear();

        notificationService.invokeNotificationApi(completedOnboarding()).await().indefinitely();

        assertEquals(List.of("{\"tenantId\":\"PNPG\"}"), tokenRequests);
        assertEquals(1, functionRequests.size());
        Map<String, List<String>> headers = functionRequests.get(0);
        assertEquals(List.of("Bearer service-token"), headers.get("Authorization"));
        assertEquals(List.of("PNPG"), headers.get("X-tenant-id"));
        assertEquals(List.of("test-function-key"), headers.get("X-functions-key"));
    }

    private static Onboarding completedOnboarding() {
        Onboarding onboarding = new Onboarding();
        onboarding.id = "onboarding-id";
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setUpdatedAt(LocalDateTime.now());
        onboarding.setActivatedAt(LocalDateTime.now());
        return onboarding;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    // System property: the Quarkus test profile and the test class are loaded by different classloaders.
    static int port() {
        return Integer.parseInt((String) System.getProperties().computeIfAbsent(
                "onboarding-cdc.test.fake-server-port", key -> String.valueOf(freePort())));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static class Profile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            String baseUrl = "http://127.0.0.1:" + port();
            return Map.of(
                    "selfcare.m2m.enabled", "true",
                    "selfcare.m2m.endpoint", baseUrl + "/token/service",
                    "selfcare.m2m.allow-insecure-http", "true",
                    "quarkus.rest-client.\"org.openapi.quarkus.onboarding_functions_json.api.NotificationsApi\".url", baseUrl,
                    "onboarding-cdc.retry", "1");
        }
    }
}