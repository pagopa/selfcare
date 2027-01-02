package it.pagopa.selfcare.onboarding.client.auth;

import it.pagopa.selfcare.m2m.MachineTokenClient;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.function.Supplier;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issues service tokens through the M2M proxy of the execution tenant. Each tenant has its own
 * proxy ({@code m2m_proxy_endpoint} output of its auth stack), configured as {@code
 * onboarding-functions.m2m.endpoint.<tenant>} ({@code M2M_TOKEN_ENDPOINT_<TENANT>}). The single
 * {@code selfcare.m2m.endpoint} is accepted only when one tenant is supported (legacy stacks): with
 * several tenants a missing per-tenant endpoint fails the startup, so a PNPG execution can never get
 * its token from the AR proxy. The default client is created only when it is actually used.
 */
@ApplicationScoped
public class TenantMachineTokenClients {

  static final String ENDPOINT_PROPERTY_PREFIX = "onboarding-functions.m2m.endpoint.";
  private static final Logger LOGGER = LoggerFactory.getLogger(TenantMachineTokenClients.class);

  private final TenantRegistry tenantRegistry;
  private final Supplier<MachineTokenClient> defaultClient;
  private final boolean enabled;
  private final boolean allowInsecureHttp;
  private final Function<String, Optional<String>> endpointLookup;
  private Map<String, MachineTokenClient> clients;

  @Inject
  public TenantMachineTokenClients(
      TenantRegistry tenantRegistry,
      Instance<MachineTokenClient> defaultClient,
      Config config,
      @ConfigProperty(name = "selfcare.m2m.enabled", defaultValue = "false") boolean enabled,
      @ConfigProperty(name = "selfcare.m2m.allow-insecure-http", defaultValue = "false")
          boolean allowInsecureHttp) {
    this(
        tenantRegistry,
        defaultClient::get,
        enabled,
        allowInsecureHttp,
        tenant -> config.getOptionalValue(endpointProperty(tenant), String.class));
  }

  TenantMachineTokenClients(
      TenantRegistry tenantRegistry,
      Supplier<MachineTokenClient> defaultClient,
      boolean enabled,
      boolean allowInsecureHttp,
      Function<String, Optional<String>> endpointLookup) {
    this.tenantRegistry = tenantRegistry;
    this.defaultClient = defaultClient;
    this.enabled = enabled;
    this.allowInsecureHttp = allowInsecureHttp;
    this.endpointLookup = endpointLookup;
  }

  static String endpointProperty(String tenant) {
    return ENDPOINT_PROPERTY_PREFIX + tenant.toLowerCase(Locale.ROOT);
  }

  @PostConstruct
  void initialize() {
    Set<String> tenants = tenantRegistry.supportedTenantIds();
    Map<String, MachineTokenClient> initializedClients = new HashMap<>();
    for (String tenant : tenants) {
      Optional<String> endpoint = endpointLookup.apply(tenant).filter(value -> !value.isBlank());
      if (!enabled) {
        initializedClients.put(tenant, defaultClient.get());
      } else if (endpoint.isPresent()) {
        initializedClients.put(
            tenant, new MachineTokenClient(true, endpoint, allowInsecureHttp));
        LOGGER.info("Tenant {} uses its own M2M endpoint", tenant);
      } else if (tenants.size() == 1) {
        initializedClients.put(tenant, defaultClient.get());
      } else {
        throw new IllegalStateException(
            "Missing M2M endpoint for tenant "
                + tenant
                + " ("
                + endpointProperty(tenant)
                + "): required when several tenants are supported");
      }
    }
    clients = Map.copyOf(initializedClients);
  }

  /** Tenants with a configured client; calling it forces the fail-closed initialization. */
  public Set<String> configuredTenants() {
    return clients.keySet();
  }

  public CompletionStage<String> token(String tenant) {
    MachineTokenClient client = clients.get(tenantRegistry.normalizeTenantId(tenant));
    if (client == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenant);
    }
    return client.token(tenant);
  }
}
