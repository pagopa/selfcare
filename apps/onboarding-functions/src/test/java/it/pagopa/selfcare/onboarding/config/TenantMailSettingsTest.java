package it.pagopa.selfcare.onboarding.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.mailer.Mailer;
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
class TenantMailSettingsTest {

  private final Mailer defaultMailer = mock(Mailer.class);
  private final Mailer arMailer = mock(Mailer.class);
  private final Mailer pnpgMailer = mock(Mailer.class);

  @Inject TenantMailSettings tenantMailSettings;
  @Inject MailTemplatePathConfig templatePaths;
  @Inject MailTemplatePlaceholdersConfig templatePlaceholders;
  @Inject Mailer injectedDefaultMailer;

  @Test
  void usesTheSettingsOfTheExecutionTenant() {
    TenantMailSettings settings = settings(Set.of("AR", "PNPG"), allValues());
    settings.initialize();

    assertTrue(settings.tenantSpecific());
    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      TenantMailSettings.MailSettings pnpg = settings.current();
      assertSame(pnpgMailer, pnpg.mailer());
      assertEquals("sender-pnpg", pnpg.sender());
      assertEquals("notification-admin-email-pnpg", pnpg.notificationAdminEmail());
      assertTrue(pnpg.emailServiceAvailable());
      assertFalse(pnpg.logoEnable());
      assertTrue(pnpg.persistUsersSendMail());
      assertEquals("path.complete-path-pnpg", pnpg.templatePaths().completePath());
      assertEquals(
          "placeholders.confirm-token-placeholder-pnpg",
          pnpg.templatePlaceholders().confirmTokenPlaceholder());
      // Values that are the same for every tenant come from the global mappings.
      assertEquals(templatePaths.deletePath(), pnpg.templatePaths().deletePath());
      assertEquals(
          templatePlaceholders.confirmTokenName(), pnpg.templatePlaceholders().confirmTokenName());
    }
    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      assertSame(arMailer, settings.current().mailer());
      assertEquals("sender-ar", settings.current().sender());
    }
  }

  @Test
  void keepsTheGlobalSettingsWithASingleTenant() {
    TenantMailSettings settings =
        settings(
            Set.of("PNPG"),
            Map.of(
                "onboarding-functions.sender-mail", "legacy-sender",
                "onboarding-functions.notification-admin-email", "legacy-admin",
                "onboarding-functions.email.service.available", "true",
                "onboarding-functions.logo-enable", "false",
                "onboarding-functions.persist-users.send-mail", "true"));
    settings.initialize();

    assertFalse(settings.tenantSpecific());
    TenantMailSettings.MailSettings legacy = settings.current();
    assertSame(defaultMailer, legacy.mailer());
    assertEquals("legacy-sender", legacy.sender());
    assertEquals("legacy-admin", legacy.notificationAdminEmail());
    assertTrue(legacy.emailServiceAvailable());
    assertFalse(legacy.logoEnable());
    assertTrue(legacy.persistUsersSendMail());
    assertSame(templatePaths, legacy.templatePaths());
    assertSame(templatePlaceholders, legacy.templatePlaceholders());
  }

  @Test
  void failsWhenATenantValueIsMissing() {
    Map<String, String> values = allValues();
    values.remove(TenantMailSettings.property("path.registration-path", "PNPG"));
    TenantMailSettings settings = settings(Set.of("AR", "PNPG"), values);

    IllegalStateException failure =
        assertThrows(IllegalStateException.class, settings::initialize);
    assertTrue(
        failure.getMessage().contains("onboarding-functions.mail.path.registration-path.pnpg"));
  }

  @Test
  void failsWhenAFlagIsNotABoolean() {
    Map<String, String> values = allValues();
    values.put(TenantMailSettings.property(TenantMailSettings.LOGO_ENABLE, "AR"), "yes");
    TenantMailSettings settings = settings(Set.of("AR", "PNPG"), values);

    IllegalStateException failure =
        assertThrows(IllegalStateException.class, settings::initialize);
    assertTrue(failure.getMessage().contains("onboarding-functions.mail.logo-enable.ar"));
  }

  @Test
  void requiresSmtpCredentialsOnlyWhenTheEmailServiceIsAvailable() {
    Map<String, String> values = allValues();
    values.remove(TenantMailSettings.mailerProperty("PNPG", "password"));
    IllegalStateException failure =
        assertThrows(
            IllegalStateException.class, settings(Set.of("AR", "PNPG"), values)::initialize);
    assertTrue(failure.getMessage().contains("quarkus.mailer.pnpg.password"));

    values.put(
        TenantMailSettings.property(TenantMailSettings.EMAIL_SERVICE_AVAILABLE, "PNPG"), "FALSE");
    TenantMailSettings settings = settings(Set.of("AR", "PNPG"), values);
    settings.initialize();
    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      assertFalse(settings.current().emailServiceAvailable());
    }
  }

  @Test
  void failsWhenATenantHasNoMailer() {
    TenantMailSettings settings =
        new TenantMailSettings(
            registry(Set.of("AR", "PNPG")),
            property -> Optional.ofNullable(allValues().get(property)),
            templatePaths,
            templatePlaceholders,
            defaultMailer,
            Map.of("AR", arMailer));

    IllegalStateException failure =
        assertThrows(IllegalStateException.class, settings::initialize);
    assertTrue(failure.getMessage().contains("No mailer for tenant PNPG"));
  }

  @Test
  void requiresATenantContextWithSeveralTenants() {
    TenantMailSettings settings = settings(Set.of("AR", "PNPG"), allValues());
    settings.initialize();

    assertThrows(IllegalArgumentException.class, settings::current);
  }

  @Test
  void bindsEachTenantToItsNamedMailer() {
    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      TenantMailSettings.MailSettings pnpg = tenantMailSettings.current();
      assertEquals("pnpg@test.it", pnpg.sender());
      assertNotSame(injectedDefaultMailer, pnpg.mailer());
      assertEquals(
          "https://imprese.dev.notifichedigitali.it/onboarding/confirm?jwt=",
          pnpg.templatePlaceholders().confirmTokenPlaceholder());
    }
  }

  @Test
  void rejectsOverridesOfUnknownMappingMethods() {
    Map<String, String> overrides = Map.of("unknownPath", "value");
    assertThrows(
        IllegalStateException.class,
        () -> TenantMailSettings.overriding(MailTemplatePathConfig.class, templatePaths, overrides));
  }

  private TenantMailSettings settings(Set<String> tenants, Map<String, String> values) {
    return new TenantMailSettings(
        registry(tenants),
        property -> Optional.ofNullable(values.get(property)),
        templatePaths,
        templatePlaceholders,
        defaultMailer,
        Map.of("AR", arMailer, "PNPG", pnpgMailer));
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
    for (String tenant : Set.of("AR", "PNPG")) {
      String suffix = "-" + tenant.toLowerCase(Locale.ROOT);
      for (String key :
          new String[] {TenantMailSettings.SENDER, TenantMailSettings.NOTIFICATION_ADMIN_EMAIL}) {
        values.put(TenantMailSettings.property(key, tenant), key + suffix);
      }
      values.put(
          TenantMailSettings.property(TenantMailSettings.EMAIL_SERVICE_AVAILABLE, tenant), "true");
      values.put(TenantMailSettings.property(TenantMailSettings.LOGO_ENABLE, tenant), "false");
      values.put(
          TenantMailSettings.property(TenantMailSettings.PERSIST_USERS_SEND_MAIL, tenant), "True");
      TenantMailSettings.TENANT_TEMPLATE_PATHS.forEach(
          key ->
              values.put(
                  TenantMailSettings.property(TenantMailSettings.TEMPLATE_PATH + key, tenant),
                  TenantMailSettings.TEMPLATE_PATH + key + suffix));
      TenantMailSettings.TENANT_PLACEHOLDERS.forEach(
          key ->
              values.put(
                  TenantMailSettings.property(TenantMailSettings.TEMPLATE_PLACEHOLDER + key, tenant),
                  TenantMailSettings.TEMPLATE_PLACEHOLDER + key + suffix));
      values.put(TenantMailSettings.mailerProperty(tenant, "username"), "user" + suffix);
      values.put(TenantMailSettings.mailerProperty(tenant, "password"), "password" + suffix);
    }
    return values;
  }
}
