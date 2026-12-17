package it.pagopa.selfcare.onboarding.client.routing;

import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.eclipse.microprofile.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base URLs of the downstream services for the execution tenant. With one supported tenant (legacy
 * stacks) the static {@code quarkus.rest-client.*.url} values are used as they are. With several
 * tenants the static URL (AR Container Apps) serves every tenant, which is propagated with {@code
 * X-Tenant-Id}; a tenant can override it ({@code onboarding-functions.services.<service>.url.<tenant>}, e.g.
 * {@code MS_USER_URL_PNPG}) only while the PNPG traffic must still reach the PNPG Container Apps
 * (PROD until the PNPG cutover).
 */
@ApplicationScoped
public class TenantServiceEndpoints {

  static final String URL_PROPERTY_PREFIX = "onboarding-functions.services.";
  private static final Logger LOGGER = LoggerFactory.getLogger(TenantServiceEndpoints.class);

  private final TenantRegistry tenantRegistry;
  private final Function<String, Optional<String>> configLookup;
  private Map<TenantService, String> staticBaseUrls;
  private Map<TenantService, Map<String, String>> tenantBaseUrls;

  @Inject
  public TenantServiceEndpoints(TenantRegistry tenantRegistry, Config config) {
    this(tenantRegistry, property -> config.getOptionalValue(property, String.class));
  }

  TenantServiceEndpoints(
      TenantRegistry tenantRegistry, Function<String, Optional<String>> configLookup) {
    this.tenantRegistry = tenantRegistry;
    this.configLookup = configLookup;
  }

  static String urlProperty(TenantService service, String tenant) {
    return URL_PROPERTY_PREFIX + service.key() + ".url." + tenant.toLowerCase(Locale.ROOT);
  }

  @PostConstruct
  void initialize() {
    Set<String> tenants = tenantRegistry.supportedTenantIds();
    if (tenants.size() == 1) {
      staticBaseUrls = Map.of();
      tenantBaseUrls = Map.of();
      LOGGER.info("Single tenant {}: downstream services use their static URLs", tenants);
      return;
    }
    Map<TenantService, String> statics = new EnumMap<>(TenantService.class);
    Map<TenantService, Map<String, String>> routes = new EnumMap<>(TenantService.class);
    for (TenantService service : TenantService.values()) {
      statics.put(service, trimTrailingSlash(required(service.staticUrlProperty(), service)));
      Map<String, String> serviceRoutes = new HashMap<>();
      for (String tenant : tenants) {
        serviceRoutes.put(
            tenant,
            configLookup
                .apply(urlProperty(service, tenant))
                .filter(value -> !value.isBlank())
                .map(TenantServiceEndpoints::trimTrailingSlash)
                .orElse(statics.get(service)));
      }
      routes.put(service, Map.copyOf(serviceRoutes));
    }
    staticBaseUrls = Map.copyOf(statics);
    tenantBaseUrls = Map.copyOf(routes);
    LOGGER.info("Downstream services routed per tenant for tenants {}", tenants);
  }

  /** False on single-tenant stacks, where requests keep their static URL. */
  public boolean routingEnabled() {
    return !tenantBaseUrls.isEmpty();
  }

  /**
   * Rewrites {@code uri}, built on the static base URL of {@code service}, onto the base URL of
   * {@code tenant}.
   *
   * @throws IllegalStateException if the request does not start with the static base URL, so a call
   *     is never sent to a URL that was not resolved for the tenant
   */
  public URI route(TenantService service, String tenant, URI uri) {
    String target = tenantBaseUrls.get(service).get(tenantRegistry.normalizeTenantId(tenant));
    if (target == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenant);
    }
    String staticBase = staticBaseUrls.get(service);
    String request = uri.toString();
    if (!startsWithBase(request, staticBase)) {
      throw new IllegalStateException(
          "Request to " + service.key() + " does not use its configured base URL");
    }
    return URI.create(target + request.substring(staticBase.length()));
  }

  private String required(String property, TenantService service) {
    return configLookup
        .apply(property)
        .filter(value -> !value.isBlank())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Missing "
                        + service.key()
                        + " URL ("
                        + property
                        + "): required when several tenants are supported"));
  }

  private static boolean startsWithBase(String request, String base) {
    if (!request.startsWith(base)) {
      return false;
    }
    if (request.length() == base.length()) {
      return true;
    }
    char next = request.charAt(base.length());
    return next == '/' || next == '?';
  }

  private static String trimTrailingSlash(String url) {
    String trimmed = url.trim();
    while (trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    return trimmed;
  }
}
