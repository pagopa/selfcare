package it.pagopa.selfcare.onboarding.client.routing;

import io.quarkus.arc.Arc;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;

/**
 * Sends the request of a generated client to the deployment of its service for the execution
 * tenant (see {@link TenantServiceEndpoints}). Registered per OpenAPI spec through {@code
 * additional-api-type-annotations} in application.properties, one subclass per service. Runs after
 * the {@code ClientHeadersFactory}, so the tenant is the {@code X-Tenant-Id} just propagated.
 */
@Priority(Priorities.USER)
public abstract class TenantRoutingFilter implements ClientRequestFilter {

  private final TenantService service;

  protected TenantRoutingFilter(TenantService service) {
    this.service = service;
  }

  @Override
  public void filter(ClientRequestContext requestContext) {
    TenantServiceEndpoints endpoints = endpoints();
    if (!endpoints.routingEnabled()) {
      return;
    }
    String tenant = requestContext.getHeaderString(TenantContext.TENANT_HEADER);
    if (tenant == null || tenant.isBlank()) {
      tenant = TenantContext.currentTenant();
    }
    String resolvedTenant = TenantContext.resolve(tenant);
    requestContext.setUri(endpoints.route(service, resolvedTenant, requestContext.getUri()));
  }

  TenantServiceEndpoints endpoints() {
    return Arc.container().instance(TenantServiceEndpoints.class).get();
  }

  public static class InstitutionMs extends TenantRoutingFilter {
    public InstitutionMs() {
      super(TenantService.INSTITUTION_MS);
    }
  }

  public static class UserMs extends TenantRoutingFilter {
    public UserMs() {
      super(TenantService.USER_MS);
    }
  }

  public static class DocumentMs extends TenantRoutingFilter {
    public DocumentMs() {
      super(TenantService.DOCUMENT_MS);
    }
  }

  public static class ProductMs extends TenantRoutingFilter {
    public ProductMs() {
      super(TenantService.PRODUCT_MS);
    }
  }

  public static class PartyRegistryProxy extends TenantRoutingFilter {
    public PartyRegistryProxy() {
      super(TenantService.PARTY_REGISTRY_PROXY);
    }
  }
}
