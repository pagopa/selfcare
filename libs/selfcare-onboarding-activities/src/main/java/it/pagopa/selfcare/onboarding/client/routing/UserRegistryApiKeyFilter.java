package it.pagopa.selfcare.onboarding.client.routing;

import io.quarkus.arc.Arc;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;

/**
 * Sets the PDV (user registry) API key of the execution tenant. The URL is the same for every
 * tenant, only the key differs. With one supported tenant the static key set by the generated
 * {@code CompositeAuthenticationProvider} is kept; with several tenants the key comes from the
 * tenant registry ({@code userRegistry.apiKeyEnvVar}) and a missing key fails the call (and the
 * startup, see {@link it.pagopa.selfcare.onboarding.config.TenantRegistryStartupValidator}).
 * Runs after the generated provider ({@code Priorities.AUTHENTICATION}) so it overrides its header.
 */
@Priority(Priorities.AUTHENTICATION + 1)
public class UserRegistryApiKeyFilter implements ClientRequestFilter {

  static final String API_KEY_HEADER = "x-api-key";

  @Override
  public void filter(ClientRequestContext requestContext) {
    TenantRegistry tenantRegistry = tenantRegistry();
    if (tenantRegistry.supportedTenantIds().size() == 1) {
      return;
    }
    String tenant = TenantContext.resolve(TenantContext.requiredTenant());
    requestContext.getHeaders().remove(API_KEY_HEADER);
    requestContext.getHeaders().putSingle(API_KEY_HEADER, tenantRegistry.userRegistryApiKey(tenant));
  }

  TenantRegistry tenantRegistry() {
    return Arc.container().instance(TenantRegistry.class).get();
  }
}
