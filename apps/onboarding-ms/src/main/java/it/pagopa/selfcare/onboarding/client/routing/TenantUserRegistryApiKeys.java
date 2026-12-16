package it.pagopa.selfcare.onboarding.client.routing;

import io.quarkus.runtime.Startup;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.Config;

/**
 * PDV (user registry) API keys per tenant. With one supported tenant the static key of the
 * generated client is kept. With several tenants every tenant must have its own key ({@code
 * onboarding-ms.user-registry.api-key.<tenant>}, e.g. {@code USER_REGISTRY_API_KEY_PNPG}),
 * otherwise the startup fails.
 */
@Slf4j
@Startup
@ApplicationScoped
public class TenantUserRegistryApiKeys {

  static final String API_KEY_PROPERTY_PREFIX = "onboarding-ms.user-registry.api-key.";

  private final TenantRegistry tenantRegistry;
  private final Function<String, Optional<String>> configLookup;
  private Map<String, String> apiKeys;

  @Inject
  public TenantUserRegistryApiKeys(TenantRegistry tenantRegistry, Config config) {
    this(tenantRegistry, property -> config.getOptionalValue(property, String.class));
  }

  TenantUserRegistryApiKeys(
      TenantRegistry tenantRegistry, Function<String, Optional<String>> configLookup) {
    this.tenantRegistry = tenantRegistry;
    this.configLookup = configLookup;
  }

  static String apiKeyProperty(String tenant) {
    return API_KEY_PROPERTY_PREFIX + tenant.toLowerCase(Locale.ROOT);
  }

  @PostConstruct
  void initialize() {
    Set<String> tenants = tenantRegistry.supportedTenantIds();
    if (tenants.size() <= 1) {
      apiKeys = Map.of();
      return;
    }
    Map<String, String> keys = new HashMap<>();
    for (String tenant : tenants) {
      String property = apiKeyProperty(tenant);
      keys.put(
          tenant,
          configLookup
              .apply(property)
              .filter(value -> !value.isBlank())
              .orElseThrow(
                  () ->
                      new IllegalStateException(
                          "Missing user registry API key for tenant "
                              + tenant
                              + " ("
                              + property
                              + "): required when several tenants are supported")));
    }
    apiKeys = Map.copyOf(keys);
    log.info("User registry API key resolved per tenant for tenants {}", tenants);
  }

  /** False on single-tenant stacks, where the static key of the generated client is used. */
  public boolean perTenant() {
    return !apiKeys.isEmpty();
  }

  public String apiKey(String tenant) {
    String key = apiKeys.get(tenantRegistry.normalizeTenantId(tenant));
    if (key == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenant);
    }
    return key;
  }
}
