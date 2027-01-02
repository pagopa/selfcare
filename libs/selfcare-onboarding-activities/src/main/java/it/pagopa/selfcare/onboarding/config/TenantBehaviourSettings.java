package it.pagopa.selfcare.onboarding.config;

import it.pagopa.selfcare.onboarding.context.TenantContext;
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
import org.eclipse.microprofile.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Behaviour flags of the execution tenant that differ between the AR and PNPG legacy stacks.
 *
 * <ul>
 *   <li>{@code force-institution-persist}: the completion always creates the institution instead of
 *       looking it up first (PNPG);
 *   <li>{@code notifications-enabled}: the onboarding notifications are sent to the Event Hub
 *       consumers and to the webhook. The legacy PNPG stack has no real Event Hub keys and its
 *       products declare no consumers, so it is disabled for PNPG: a PNPG onboarding can never be
 *       published on the AR topics or webhook.
 * </ul>
 *
 * <p>With one supported tenant (legacy stacks) the global properties are used as they are. With
 * several tenants every tenant must declare both flags ({@code
 * onboarding-functions.behaviour.<key>.<tenant>}, e.g. {@code FORCE_INSTITUTION_PERSIST_PNPG}),
 * otherwise the startup fails.
 */
@ApplicationScoped
public class TenantBehaviourSettings {

  static final String PROPERTY_PREFIX = "onboarding-functions.behaviour.";
  static final String FORCE_INSTITUTION_PERSIST = "force-institution-persist";
  static final String NOTIFICATIONS_ENABLED = "notifications-enabled";

  private static final String LEGACY_FORCE_INSTITUTION_PERSIST =
      "onboarding-functions.force-institution-persist";
  private static final Logger LOGGER = LoggerFactory.getLogger(TenantBehaviourSettings.class);

  /** Behaviour flags of one tenant. */
  public record BehaviourSettings(boolean forceInstitutionPersist, boolean notificationsEnabled) {}

  private final TenantRegistry tenantRegistry;
  private final Function<String, Optional<String>> configLookup;
  private BehaviourSettings singleTenantSettings;
  private Map<String, BehaviourSettings> settingsByTenant;

  @Inject
  public TenantBehaviourSettings(TenantRegistry tenantRegistry, Config config) {
    this(tenantRegistry, property -> config.getOptionalValue(property, String.class));
  }

  TenantBehaviourSettings(
      TenantRegistry tenantRegistry, Function<String, Optional<String>> configLookup) {
    this.tenantRegistry = tenantRegistry;
    this.configLookup = configLookup;
  }

  static String property(String key, String tenant) {
    return PROPERTY_PREFIX + key + "." + tenant.toLowerCase(Locale.ROOT);
  }

  @PostConstruct
  void initialize() {
    Set<String> tenants = tenantRegistry.supportedTenantIds();
    if (tenants.size() == 1) {
      singleTenantSettings =
          new BehaviourSettings(
              configLookup
                  .apply(LEGACY_FORCE_INSTITUTION_PERSIST)
                  .map(value -> Boolean.parseBoolean(value.trim()))
                  .orElse(false),
              true);
      settingsByTenant = Map.of();
      LOGGER.info("Single tenant {}: behaviour flags use the global settings", tenants);
      return;
    }
    Map<String, BehaviourSettings> settings = new HashMap<>();
    for (String tenant : tenants) {
      BehaviourSettings tenantSettings =
          new BehaviourSettings(
              flag(FORCE_INSTITUTION_PERSIST, tenant), flag(NOTIFICATIONS_ENABLED, tenant));
      settings.put(tenant, tenantSettings);
      LOGGER.info("Tenant {} behaviour flags: {}", tenant, tenantSettings);
    }
    settingsByTenant = Map.copyOf(settings);
  }

  /** False on single-tenant stacks, where the global settings are used. */
  public boolean tenantSpecific() {
    return !settingsByTenant.isEmpty();
  }

  /**
   * Flags of the execution tenant.
   *
   * @throws IllegalArgumentException if several tenants are supported and no tenant context is open
   */
  public BehaviourSettings current() {
    if (singleTenantSettings != null) {
      return singleTenantSettings;
    }
    String tenant = tenantRegistry.normalizeTenantId(TenantContext.requiredTenant());
    BehaviourSettings settings = settingsByTenant.get(tenant);
    if (settings == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenant);
    }
    return settings;
  }

  private boolean flag(String key, String tenant) {
    String property = property(key, tenant);
    String value =
        configLookup
            .apply(property)
            .map(String::trim)
            .filter(v -> !v.isEmpty())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Missing behaviour setting "
                            + key
                            + " for tenant "
                            + tenant
                            + " ("
                            + property
                            + "): required when several tenants are supported"));
    if ("true".equalsIgnoreCase(value)) {
      return true;
    }
    if ("false".equalsIgnoreCase(value)) {
      return false;
    }
    throw new IllegalStateException(
        "Invalid behaviour setting " + property + ": expected true or false");
  }
}
