package it.pagopa.selfcare.onboarding.client.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

@QuarkusTest
class UserRegistryApiKeyFilterTest {

  private final TenantRegistry registry = mock(TenantRegistry.class);
  private final ClientRequestContext request = mock(ClientRequestContext.class);
  private final MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();

  @Test
  void replacesTheStaticKeyWithTheKeyOfTheExecutionTenant() {
    when(registry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
    when(registry.userRegistryApiKey("PNPG")).thenReturn("pnpg-key");
    when(request.getHeaders()).thenReturn(headers);
    headers.putSingle(UserRegistryApiKeyFilter.API_KEY_HEADER, "static-key");

    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      filter().filter(request);
    }

    assertEquals(List.of("pnpg-key"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void keepsTheStaticKeyWithASingleTenant() {
    when(registry.supportedTenantIds()).thenReturn(Set.of("AR"));
    when(request.getHeaders()).thenReturn(headers);
    headers.putSingle(UserRegistryApiKeyFilter.API_KEY_HEADER, "static-key");

    filter().filter(request);

    assertEquals(List.of("static-key"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void failsWithoutExecutionTenant() {
    when(registry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));

    UserRegistryApiKeyFilter filter = filter();
    assertThrows(IllegalArgumentException.class, () -> filter.filter(request));
  }

  @Test
  void readsTheKeyFromTheTenantRegistry() {
    when(request.getHeaders()).thenReturn(headers);

    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      new UserRegistryApiKeyFilter().filter(request);
    }

    assertEquals(List.of("123"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  private UserRegistryApiKeyFilter filter() {
    return new UserRegistryApiKeyFilter() {
      @Override
      TenantRegistry tenantRegistry() {
        return registry;
      }
    };
  }
}
