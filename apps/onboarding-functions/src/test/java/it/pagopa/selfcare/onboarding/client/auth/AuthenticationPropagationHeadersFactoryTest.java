package it.pagopa.selfcare.onboarding.client.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.m2m.MachineTokenClient;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.MultivaluedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

@QuarkusTest
class AuthenticationPropagationHeadersFactoryTest {

  @Inject AuthenticationPropagationHeadersFactory factory;

  @InjectMock MachineTokenClient machineTokenClient;

  @Test
  void addsServiceTokenOfIncomingTenant() {
    MultivaluedHashMap<String, String> incoming = new MultivaluedHashMap<>();
    incoming.put(TenantContext.TENANT_HEADER, List.of("AR"));
    MultivaluedHashMap<String, String> outgoing = new MultivaluedHashMap<>();
    when(machineTokenClient.token("AR")).thenReturn(CompletableFuture.completedFuture("ar-token"));

    factory.update(incoming, outgoing);

    assertEquals(List.of("Bearer ar-token"), outgoing.get("Authorization"));
    assertEquals(List.of("AR"), outgoing.get(TenantContext.TENANT_HEADER));
  }

  @Test
  void addsServiceTokenOfFunctionContextTenant() {
    MultivaluedHashMap<String, String> outgoing = new MultivaluedHashMap<>();
    when(machineTokenClient.token("PNPG")).thenReturn(CompletableFuture.completedFuture("pnpg-token"));

    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      factory.update(new MultivaluedHashMap<>(), outgoing);
    }

    assertEquals(List.of("Bearer pnpg-token"), outgoing.get("Authorization"));
    assertEquals(List.of("PNPG"), outgoing.get(TenantContext.TENANT_HEADER));
  }

  @Test
  void failsWhenAuthIsUnavailable() {
    MultivaluedHashMap<String, String> incoming = new MultivaluedHashMap<>();
    incoming.put(TenantContext.TENANT_HEADER, List.of("AR"));
    MultivaluedHashMap<String, String> outgoing = new MultivaluedHashMap<>();
    when(machineTokenClient.token("AR"))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("HTTP 502")));

    assertThrows(IllegalStateException.class, () -> factory.update(incoming, outgoing));
    assertFalse(outgoing.containsKey("Authorization"));
  }

  @Test
  void rejectsMissingTenant() {
    assertThrows(
        IllegalArgumentException.class,
        () -> factory.update(new MultivaluedHashMap<>(), new MultivaluedHashMap<>()));
    verify(machineTokenClient, never()).token(any());
  }
}