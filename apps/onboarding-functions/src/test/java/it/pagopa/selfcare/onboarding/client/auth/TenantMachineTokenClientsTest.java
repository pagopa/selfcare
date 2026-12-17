package it.pagopa.selfcare.onboarding.client.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.m2m.MachineTokenClient;
import it.pagopa.selfcare.tenant.TenantRegistry;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantMachineTokenClientsTest {

  private final MachineTokenClient defaultClient = mock(MachineTokenClient.class);

  @Test
  void usesTheDedicatedEndpointOfEachTenant() {
    TenantMachineTokenClients clients =
        clients(
            Set.of("AR", "PNPG"),
            true,
            Map.of("AR", "https://ar.example/token", "PNPG", "https://pnpg.example/token"));
    clients.initialize();

    assertEquals(Set.of("AR", "PNPG"), clients.configuredTenants());
  }

  @Test
  void failsWhenATenantHasNoEndpointAndSeveralTenantsAreSupported() {
    TenantMachineTokenClients clients =
        clients(Set.of("AR", "PNPG"), true, Map.of("AR", "https://ar.example/token"));

    IllegalStateException failure = assertThrows(IllegalStateException.class, clients::initialize);
    assertTrue(failure.getMessage().contains("onboarding-functions.m2m.endpoint.pnpg"));
  }

  @Test
  void fallsBackToTheDefaultClientWithASingleTenant() {
    when(defaultClient.token("PNPG")).thenReturn(CompletableFuture.completedFuture("pnpg-token"));
    TenantMachineTokenClients clients =
        clients(Set.of("PNPG"), true, Map.of());
    clients.initialize();

    assertEquals("pnpg-token", clients.token("PNPG").toCompletableFuture().join());
  }

  @Test
  void usesTheDefaultClientWhenM2mIsDisabled() {
    when(defaultClient.token("AR")).thenReturn(CompletableFuture.completedFuture("ar-token"));
    TenantMachineTokenClients clients =
        clients(Set.of("AR", "PNPG"), false, Map.of());
    clients.initialize();

    assertEquals("ar-token", clients.token("AR").toCompletableFuture().join());
  }

  @Test
  void rejectsUnsupportedTenant() {
    TenantMachineTokenClients clients =
        clients(Set.of("AR"), false, Map.of());
    clients.initialize();

    assertThrows(IllegalStateException.class, () -> clients.token("XX"));
  }

  private TenantMachineTokenClients clients(
      Set<String> tenants, boolean enabled, Map<String, String> endpoints) {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(tenants);
    when(registry.normalizeTenantId("AR")).thenReturn("AR");
    when(registry.normalizeTenantId("PNPG")).thenReturn("PNPG");
    when(registry.normalizeTenantId("XX")).thenReturn("XX");
    TenantMachineTokenClients clients =
        new TenantMachineTokenClients(
            registry,
            () -> defaultClient,
            enabled,
            false,
            tenant -> Optional.ofNullable(endpoints.get(tenant)));
    return clients;
  }
}
