package it.pagopa.selfcare.onboarding.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantBehaviourSettingsTest {

  @Inject TenantBehaviourSettings tenantBehaviourSettings;

  @Test
  void usesTheFlagsOfTheExecutionTenant() {
    TenantBehaviourSettings settings = settings(Set.of("AR", "PNPG"), allValues());
    settings.initialize();

    assertTrue(settings.tenantSpecific());
    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      assertTrue(settings.current().forceInstitutionPersist());
      assertFalse(settings.current().notificationsEnabled());
    }
    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      assertFalse(settings.current().forceInstitutionPersist());
      assertTrue(settings.current().notificationsEnabled());
    }
  }

  @Test
  void keepsTheGlobalFlagWithASingleTenant() {
    TenantBehaviourSettings settings =
        settings(Set.of("PNPG"), Map.of("onboarding-functions.force-institution-persist", "true"));
    settings.initialize();

    assertFalse(settings.tenantSpecific());
    assertEquals(new TenantBehaviourSettings.BehaviourSettings(true, true), settings.current());
  }

  @Test
  void failsWhenATenantFlagIsMissing() {
    Map<String, String> values = allValues();
    values.remove("onboarding-functions.behaviour.notifications-enabled.pnpg");
    TenantBehaviourSettings settings = settings(Set.of("AR", "PNPG"), values);

    IllegalStateException error = assertThrows(IllegalStateException.class, settings::initialize);
    assertTrue(
        error.getMessage().contains("onboarding-functions.behaviour.notifications-enabled.pnpg"));
  }

  @Test
  void failsWhenAFlagIsNotABoolean() {
    Map<String, String> values = allValues();
    values.put("onboarding-functions.behaviour.force-institution-persist.ar", "yes");
    TenantBehaviourSettings settings = settings(Set.of("AR", "PNPG"), values);

    assertThrows(IllegalStateException.class, settings::initialize);
  }

  @Test
  void requiresATenantContextWithSeveralTenants() {
    TenantBehaviourSettings settings = settings(Set.of("AR", "PNPG"), allValues());
    settings.initialize();

    assertThrows(IllegalArgumentException.class, settings::current);
  }

  @Test
  void readsTheTenantFlagsFromTheConfiguration() {
    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      assertTrue(tenantBehaviourSettings.current().forceInstitutionPersist());
      assertFalse(tenantBehaviourSettings.current().notificationsEnabled());
    }
  }

  private static TenantBehaviourSettings settings(Set<String> tenants, Map<String, String> values) {
    return new TenantBehaviourSettings(
        registry(tenants), property -> Optional.ofNullable(values.get(property)));
  }

  private static TenantRegistry registry(Set<String> tenants) {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(tenants);
    when(registry.normalizeTenantId(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(invocation -> invocation.getArgument(0, String.class).toUpperCase(Locale.ROOT));
    return registry;
  }

  private static Map<String, String> allValues() {
    Map<String, String> values = new HashMap<>();
    values.put("onboarding-functions.behaviour.force-institution-persist.ar", "false");
    values.put("onboarding-functions.behaviour.force-institution-persist.pnpg", " TRUE ");
    values.put("onboarding-functions.behaviour.notifications-enabled.ar", "true");
    values.put("onboarding-functions.behaviour.notifications-enabled.pnpg", "false");
    return values;
  }
}
