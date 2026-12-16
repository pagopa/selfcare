package it.pagopa.selfcare.onboarding.config;

import io.quarkus.runtime.StartupEvent;
import it.pagopa.selfcare.onboarding.client.auth.TenantMachineTokenClients;
import it.pagopa.selfcare.onboarding.client.routing.TenantServiceEndpoints;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Validates the tenant configuration at startup (fail-closed, SELC-14.9 / SELC-17.6), as in
 * document-ms: {@link TenantRegistry} is a lazy bean that checks itself (including the mandatory
 * {@code contracts} storage) in {@code @PostConstruct}, so without this observer an invalid
 * registry or a tenant without {@code jwt.session.audience} would surface only on the first
 * request or orchestration. Injecting the per-tenant Mongo clients and M2M clients creates them
 * eagerly, so a tenant without its Mongo connection string or (with several tenants) its M2M
 * endpoint, its downstream service URLs, its user registry (PDV) API key, its mail settings or its behaviour flags also
 * fails the startup.
 */
@ApplicationScoped
public class TenantRegistryStartupValidator {

  private static final Logger log = LoggerFactory.getLogger(TenantRegistryStartupValidator.class);

  void onStart(
      @Observes StartupEvent event,
      TenantRegistry tenantRegistry,
      TenantMongoClientProducer mongoClients,
      TenantMachineTokenClients machineTokenClients,
      TenantServiceEndpoints serviceEndpoints,
      TenantMailSettings mailSettings,
      TenantBehaviourSettings behaviourSettings) {
    validate(tenantRegistry);
    log.info("M2M clients configured for tenants {}", machineTokenClients.configuredTenants());
    log.info("Downstream services routed per tenant: {}", serviceEndpoints.routingEnabled());
    log.info("Mail settings per tenant: {}", mailSettings.tenantSpecific());
    log.info("Behaviour flags per tenant: {}", behaviourSettings.tenantSpecific());
  }

  static void validate(TenantRegistry tenantRegistry) {
    log.info("Tenant registry validated, supported tenants: {}", tenantRegistry.supportedTenantIds());
    tenantRegistry
        .supportedTenantIds()
        .forEach(
            tenantId ->
                log.info(
                    "Tenant {} uses JWT session audience {}",
                    tenantId,
                    requiredSessionAudience(tenantRegistry, tenantId)));
    long distinctKeys =
        tenantRegistry.supportedTenantIds().stream()
            .map(tenantId -> tenantRegistry.jwtPublicKey(tenantId).orElse(tenantId))
            .distinct()
            .count();
    if (distinctKeys < tenantRegistry.supportedTenantIds().size()) {
      log.warn(
          "Several tenants share the same JWT public key: tokens without the tenant_id claim cannot"
              + " be told apart and are attributed to the X-Tenant-Id tenant");
    }
    if (tenantRegistry.supportedTenantIds().size() > 1) {
      tenantRegistry.supportedTenantIds().forEach(tenantRegistry::userRegistryApiKey);
    }
  }

  private static String requiredSessionAudience(TenantRegistry tenantRegistry, String tenantId) {
    return tenantRegistry
        .jwtSessionAudience(tenantId)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "No JWT session audience configured for tenant " + tenantId));
  }
}
