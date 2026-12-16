package it.pagopa.selfcare.onboarding.client.routing;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.tenant.TenantContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.client.ClientRequestContext;
import java.net.URI;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantRoutingFilterTest {

  private static final URI STATIC_URI = URI.create("http://static/products/1");
  private static final URI AR_URI = URI.create("https://ar/products/1");
  private static final URI PNPG_URI = URI.create("https://pnpg/products/1");

  @Inject TenantContext tenantContext;
  @Inject TenantServiceEndpoints realEndpoints;

  private final TenantServiceEndpoints endpoints = mock(TenantServiceEndpoints.class);
  private final ClientRequestContext request = mock(ClientRequestContext.class);

  @Test
  void routesPnpgRequestsOnTheTenantHeaderSetByTheHeadersFactory() {
    when(endpoints.routingEnabled()).thenReturn(true);
    when(request.getUri()).thenReturn(STATIC_URI);
    when(request.getHeaderString(RequestTenant.TENANT_HEADER)).thenReturn("PNPG");
    when(endpoints.route(TenantService.PRODUCT_MS, "PNPG", STATIC_URI)).thenReturn(PNPG_URI);

    filter().filter(request);

    verify(request).setUri(PNPG_URI);
  }

  @Test
  void routesArRequestsOnTheTenantHeaderSetByTheHeadersFactory() {
    when(endpoints.routingEnabled()).thenReturn(true);
    when(request.getUri()).thenReturn(STATIC_URI);
    when(request.getHeaderString(RequestTenant.TENANT_HEADER)).thenReturn("AR");
    when(endpoints.route(TenantService.PRODUCT_MS, "AR", STATIC_URI)).thenReturn(AR_URI);

    filter().filter(request);

    verify(request).setUri(AR_URI);
  }

  @Test
  void fallsBackToTheTenantOfTheHttpRequest() {
    when(endpoints.routingEnabled()).thenReturn(true);
    when(request.getUri()).thenReturn(STATIC_URI);
    when(endpoints.route(TenantService.PRODUCT_MS, "PNPG", STATIC_URI)).thenReturn(PNPG_URI);

    withTenant("PNPG", () -> filter().filter(request));

    verify(request).setUri(PNPG_URI);
  }

  @Test
  void failsWithoutTenant() {
    when(endpoints.routingEnabled()).thenReturn(true);

    TenantRoutingFilter filter = filter();
    assertThrows(IllegalStateException.class, () -> filter.filter(request));
    verify(request, never()).setUri(any());
  }

  @Test
  void leavesTheRequestUntouchedWhenRoutingIsDisabled() {
    when(endpoints.routingEnabled()).thenReturn(false);

    filter().filter(request);

    verify(request, never()).setUri(any());
  }

  @Test
  void usesTheRealEndpointsBeanBuiltFromTheConfiguration() {
    assertTrue(realEndpoints.routingEnabled());
    String staticUrl =
        ConfigProvider.getConfig()
            .getValue(TenantService.PRODUCT_MS.staticUrlProperty(), String.class);
    URI productUri = URI.create(staticUrl + "/product/prod-pn-pg");
    when(request.getUri()).thenReturn(productUri);
    when(request.getHeaderString(RequestTenant.TENANT_HEADER)).thenReturn("pnpg");

    new TenantRoutingFilter.ProductMs().filter(request);

    verify(request).setUri(productUri);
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

  private TenantRoutingFilter filter() {
    return new TenantRoutingFilter.ProductMs() {
      @Override
      TenantServiceEndpoints endpoints() {
        return endpoints;
      }
    };
  }
}
