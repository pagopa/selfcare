package it.pagopa.selfcare.onboarding.client.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.inject.Inject;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class UserRegistryApiKeyFilterTest {

  @Inject TenantContext tenantContext;

  private final ClientRequestContext request = mock(ClientRequestContext.class);
  private final MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();

  @BeforeEach
  void setUp() {
    when(request.getHeaders()).thenReturn(headers);
    headers.putSingle(UserRegistryApiKeyFilter.API_KEY_HEADER, "static-key");
  }

  @Test
  void replacesTheStaticKeyWithTheKeyOfTheRequestTenant() {
    withTenant("PNPG", () -> new UserRegistryApiKeyFilter().filter(request));

    assertEquals(
        List.of("example-api-key-pnpg"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void prefersTheTenantHeaderOfTheOutgoingRequest() {
    when(request.getHeaderString(RequestTenant.TENANT_HEADER)).thenReturn("ar");

    withTenant("PNPG", () -> new UserRegistryApiKeyFilter().filter(request));

    assertEquals(
        List.of("example-api-key-ar"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void failsWithoutTenant() {
    UserRegistryApiKeyFilter filter = new UserRegistryApiKeyFilter();

    assertThrows(IllegalStateException.class, () -> filter.filter(request));
    assertEquals(List.of("static-key"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void keepsTheStaticKeyWithASingleTenant() {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(Set.of("AR"));
    TenantUserRegistryApiKeys singleTenant =
        new TenantUserRegistryApiKeys(registry, property -> Optional.empty());
    singleTenant.initialize();
    UserRegistryApiKeyFilter filter =
        new UserRegistryApiKeyFilter() {
          @Override
          TenantUserRegistryApiKeys apiKeys() {
            return singleTenant;
          }
        };

    filter.filter(request);

    assertEquals(List.of("static-key"), headers.get(UserRegistryApiKeyFilter.API_KEY_HEADER));
  }

  @Test
  void failsAtStartupWhenATenantHasNoKeyAndSeveralTenantsAreSupported() {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
    Map<String, String> keys = Map.of(TenantUserRegistryApiKeys.apiKeyProperty("AR"), "ar-key");
    TenantUserRegistryApiKeys apiKeys =
        new TenantUserRegistryApiKeys(registry, property -> Optional.ofNullable(keys.get(property)));

    IllegalStateException failure = assertThrows(IllegalStateException.class, apiKeys::initialize);
    assertTrue(failure.getMessage().contains("onboarding-ms.user-registry.api-key.pnpg"));
  }

  private void withTenant(String tenant, Runnable action) {
    ManagedContext requestContext = Arc.container().requestContext();
    boolean activated = !requestContext.isActive();
    if (activated) {
      requestContext.activate();
    }
    try {
      tenantContext.setTenantId(tenant);
      action.run();
    } finally {
      tenantContext.clear();
      if (activated) {
        requestContext.terminate();
      }
    }
  }
}
