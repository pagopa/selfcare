package it.pagopa.selfcare.onboarding.client.routing;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.ws.rs.client.ClientRequestContext;
import java.net.URI;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantRoutingFilterTest {

  private static final URI STATIC_URI = URI.create("http://static/users/1");
  private static final URI PNPG_URI = URI.create("https://pnpg/users/1");

  private final TenantServiceEndpoints endpoints = mock(TenantServiceEndpoints.class);
  private final ClientRequestContext request = mock(ClientRequestContext.class);

  @Test
  void routesOnTheTenantHeaderSetByTheHeadersFactory() {
    when(endpoints.routingEnabled()).thenReturn(true);
    when(request.getUri()).thenReturn(STATIC_URI);
    when(request.getHeaderString(TenantContext.TENANT_HEADER)).thenReturn("pnpg");
    when(endpoints.route(TenantService.USER_MS, "PNPG", STATIC_URI)).thenReturn(PNPG_URI);

    filter().filter(request);

    verify(request).setUri(PNPG_URI);
  }

  @Test
  void fallsBackToTheExecutionTenant() {
    when(endpoints.routingEnabled()).thenReturn(true);
    when(request.getUri()).thenReturn(STATIC_URI);
    when(endpoints.route(TenantService.USER_MS, "PNPG", STATIC_URI)).thenReturn(PNPG_URI);

    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      filter().filter(request);
    }

    verify(request).setUri(PNPG_URI);
  }

  @Test
  void failsWithoutTenant() {
    when(endpoints.routingEnabled()).thenReturn(true);

    TenantRoutingFilter filter = filter();
    assertThrows(IllegalArgumentException.class, () -> filter.filter(request));
    verify(request, never()).setUri(any());
  }

  @Test
  void leavesTheRequestUntouchedWhenRoutingIsDisabled() {
    when(endpoints.routingEnabled()).thenReturn(false);

    filter().filter(request);

    verify(request, never()).setUri(any());
  }

  @Test
  void usesTheRealEndpointsBean() {
    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      when(request.getUri()).thenReturn(URI.create("http://localhost:8087/users/1"));
      new TenantRoutingFilter.UserMs().filter(request);
    }

    verify(request).setUri(URI.create("http://localhost:8087/users/1"));
  }

  private TenantRoutingFilter filter() {
    return new TenantRoutingFilter.UserMs() {
      @Override
      TenantServiceEndpoints endpoints() {
        return endpoints;
      }
    };
  }
}
