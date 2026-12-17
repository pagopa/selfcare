package it.pagopa.selfcare.onboarding.client.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import it.pagopa.selfcare.tenant.TenantRegistry;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TenantServiceEndpointsTest {

  private static final String STATIC_CORE = "http://core-static/";

  @Test
  void rewritesTheStaticBaseUrlOntoTheTenantUrl() {
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR", "PNPG"), allUrls());
    endpoints.initialize();

    assertTrue(endpoints.routingEnabled());
    assertEquals(
        URI.create("https://pnpg-core/institutions/1?productId=prod-pn-pg"),
        endpoints.route(
            TenantService.INSTITUTION_MS,
            "PNPG",
            URI.create("http://core-static/institutions/1?productId=prod-pn-pg")));
    assertEquals(
        URI.create("https://ar-core/institutions"),
        endpoints.route(
            TenantService.INSTITUTION_MS, "AR", URI.create("http://core-static/institutions")));
  }

  @Test
  void keepsStaticUrlsWithASingleTenant() {
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR"), Map.of());
    endpoints.initialize();

    assertFalse(endpoints.routingEnabled());
  }

  @Test
  void usesTheStaticUrlWhenATenantHasNoOverride() {
    Map<String, String> urls = allUrls();
    urls.remove(TenantServiceEndpoints.urlProperty(TenantService.USER_MS, "PNPG"));
    urls.put(TenantServiceEndpoints.urlProperty(TenantService.PRODUCT_MS, "PNPG"), " ");
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR", "PNPG"), urls);
    endpoints.initialize();

    assertEquals(
        URI.create("http://user-ms/users/1"),
        endpoints.route(TenantService.USER_MS, "PNPG", URI.create("http://user-ms/users/1")));
    assertEquals(
        URI.create("http://product-ms/products"),
        endpoints.route(
            TenantService.PRODUCT_MS, "PNPG", URI.create("http://product-ms/products")));
    assertEquals(
        URI.create("https://ar-core/users/1"),
        endpoints.route(TenantService.USER_MS, "AR", URI.create("http://user-ms/users/1")));
  }

  @Test
  void failsAtStartupWhenTheStaticUrlIsMissingAndSeveralTenantsAreSupported() {
    Map<String, String> urls = allUrls();
    urls.remove(TenantService.DOCUMENT_MS.staticUrlProperty());
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR", "PNPG"), urls);

    assertThrows(IllegalStateException.class, endpoints::initialize);
  }

  @Test
  void failsWhenTheRequestDoesNotUseTheStaticBaseUrl() {
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR", "PNPG"), allUrls());
    endpoints.initialize();

    URI otherHost = URI.create("http://core-static-other/x");
    URI foreignHost = URI.create("http://evil/x");
    assertThrows(
        IllegalStateException.class,
        () -> endpoints.route(TenantService.INSTITUTION_MS, "AR", otherHost));
    assertThrows(
        IllegalStateException.class,
        () -> endpoints.route(TenantService.INSTITUTION_MS, "AR", foreignHost));
  }

  @Test
  void rejectsUnsupportedTenant() {
    TenantServiceEndpoints endpoints = endpoints(Set.of("AR", "PNPG"), allUrls());
    endpoints.initialize();

    URI uri = URI.create("http://core-static/x");
    assertThrows(
        IllegalStateException.class,
        () -> endpoints.route(TenantService.INSTITUTION_MS, "XX", uri));
  }

  private static Map<String, String> allUrls() {
    Map<String, String> urls = new HashMap<>();
    for (TenantService service : TenantService.values()) {
      urls.put(
          service.staticUrlProperty(),
          service == TenantService.INSTITUTION_MS ? STATIC_CORE : "http://" + service.key());
      urls.put(TenantServiceEndpoints.urlProperty(service, "AR"), "https://ar-core/");
      urls.put(TenantServiceEndpoints.urlProperty(service, "PNPG"), "https://pnpg-core");
    }
    return urls;
  }

  private static TenantServiceEndpoints endpoints(Set<String> tenants, Map<String, String> urls) {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(tenants);
    when(registry.normalizeTenantId("AR")).thenReturn("AR");
    when(registry.normalizeTenantId("PNPG")).thenReturn("PNPG");
    when(registry.normalizeTenantId("XX")).thenReturn("XX");
    return new TenantServiceEndpoints(registry, property -> Optional.ofNullable(urls.get(property)));
  }
}
