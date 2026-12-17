package it.pagopa.selfcare.onboarding.client.routing;

import io.quarkus.arc.Arc;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;

/**
 * Sets the PDV (user registry) API key of the request tenant: the URL is the same for every tenant,
 * only the key differs (see {@link TenantUserRegistryApiKeys}). Runs after the generated {@code
 * CompositeAuthenticationProvider} ({@code Priorities.AUTHENTICATION}) so it overrides its header.
 */
@Priority(Priorities.AUTHENTICATION + 1)
public class UserRegistryApiKeyFilter implements ClientRequestFilter {

  static final String API_KEY_HEADER = "x-api-key";

  @Override
  public void filter(ClientRequestContext requestContext) {
    TenantUserRegistryApiKeys apiKeys = apiKeys();
    if (!apiKeys.perTenant()) {
      return;
    }
    String apiKey = apiKeys.apiKey(RequestTenant.of(requestContext));
    requestContext.getHeaders().remove(API_KEY_HEADER);
    requestContext.getHeaders().putSingle(API_KEY_HEADER, apiKey);
  }

  TenantUserRegistryApiKeys apiKeys() {
    return Arc.container().instance(TenantUserRegistryApiKeys.class).get();
  }
}
