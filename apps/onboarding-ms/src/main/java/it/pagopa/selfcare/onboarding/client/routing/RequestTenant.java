package it.pagopa.selfcare.onboarding.client.routing;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ArcContainer;
import it.pagopa.selfcare.tenant.TenantContext;
import jakarta.ws.rs.client.ClientRequestContext;
import java.util.Optional;

/**
 * Tenant of an outgoing request: the {@code X-Tenant-Id} already set on it (by the {@code
 * ClientHeadersFactory}) or, when absent, the tenant of the active HTTP request. Without either
 * the request fails, so a call is never routed with an implicit tenant.
 */
final class RequestTenant {

  static final String TENANT_HEADER = "X-Tenant-Id";

  private RequestTenant() {}

  static String of(ClientRequestContext requestContext) {
    String tenant = requestContext.getHeaderString(TENANT_HEADER);
    if (tenant != null && !tenant.isBlank()) {
      return tenant;
    }
    return executionTenant()
        .orElseThrow(
            () -> new IllegalStateException("No tenant available for the outgoing request"));
  }

  private static Optional<String> executionTenant() {
    ArcContainer container = Arc.container();
    if (container == null || !container.requestContext().isActive()) {
      return Optional.empty();
    }
    TenantContext tenantContext = container.instance(TenantContext.class).get();
    return tenantContext.isInitialized()
        ? Optional.of(tenantContext.requiredTenantId())
        : Optional.empty();
  }
}
