package it.pagopa.selfcare.onboarding.config;

import io.quarkus.mailer.Mailer;
import io.quarkus.mailer.MailerName;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.eclipse.microprofile.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Mail settings of the execution tenant (SELC-17.1): SMTP account, sender, admin address, links,
 * the templates that differ between tenants and the mail flags.
 *
 * <p>With one supported tenant (legacy stacks) the global properties and the default mailer are
 * used as they are. With several tenants every tenant must declare all of its values ({@code
 * onboarding-functions.mail.<key>.<tenant>}, e.g. {@code MAIL_SENDER_ADDRESS_PNPG}) and have its
 * named mailer ({@code quarkus.mailer.<tenant>.*}), otherwise the startup fails: there is no
 * fallback, so a PNPG mail can never be sent with the AR account, links or templates. The other
 * template paths and the placeholder names are the same for every tenant.
 */
@ApplicationScoped
public class TenantMailSettings {

  static final String PROPERTY_PREFIX = "onboarding-functions.mail.";
  static final String SENDER = "sender";
  static final String NOTIFICATION_ADMIN_EMAIL = "notification-admin-email";
  static final String EMAIL_SERVICE_AVAILABLE = "email-service-available";
  static final String LOGO_ENABLE = "logo-enable";
  static final String PERSIST_USERS_SEND_MAIL = "persist-users-send-mail";
  static final String TEMPLATE_PATH = "path.";
  static final String TEMPLATE_PLACEHOLDER = "placeholders.";

  /** {@link MailTemplatePathConfig} entries that differ between tenants. */
  static final List<String> TENANT_TEMPLATE_PATHS =
      List.of(
          "complete-path",
          "registration-path",
          "registration-aggregator-path",
          "registration-user-path",
          "registration-user-new-manager-path");

  /** {@link MailTemplatePlaceholdersConfig} values (links) that differ between tenants. */
  static final List<String> TENANT_PLACEHOLDERS =
      List.of(
          "admin-link",
          "complete-selfcare-placeholder",
          "confirm-token-placeholder",
          "confirm-token-user-placeholder",
          "confirm-token-contract-update-placeholder",
          "reject-token-placeholder",
          "reject-onboarding-url-value");

  private static final String LEGACY_SENDER = "onboarding-functions.sender-mail";
  private static final String LEGACY_NOTIFICATION_ADMIN_EMAIL =
      "onboarding-functions.notification-admin-email";
  private static final String LEGACY_EMAIL_SERVICE_AVAILABLE =
      "onboarding-functions.email.service.available";
  private static final String LEGACY_LOGO_ENABLE = "onboarding-functions.logo-enable";
  private static final String LEGACY_PERSIST_USERS_SEND_MAIL =
      "onboarding-functions.persist-users.send-mail";
  private static final Logger LOGGER = LoggerFactory.getLogger(TenantMailSettings.class);

  /** Mail settings of one tenant. */
  public record MailSettings(
      Mailer mailer,
      String sender,
      String notificationAdminEmail,
      boolean emailServiceAvailable,
      boolean logoEnable,
      boolean persistUsersSendMail,
      MailTemplatePathConfig templatePaths,
      MailTemplatePlaceholdersConfig templatePlaceholders) {}

  private final TenantRegistry tenantRegistry;
  private final Function<String, Optional<String>> configLookup;
  private final MailTemplatePathConfig templatePaths;
  private final MailTemplatePlaceholdersConfig templatePlaceholders;
  private final Mailer defaultMailer;
  private final Map<String, Mailer> tenantMailers;
  private MailSettings singleTenantSettings;
  private Map<String, MailSettings> settingsByTenant;

  /**
   * Named mailers are created by Quarkus only for the names injected with {@link MailerName}, so a
   * new tenant needs its mailer here and its {@code quarkus.mailer.<tenant>.*} properties.
   */
  @Inject
  public TenantMailSettings(
      TenantRegistry tenantRegistry,
      Config config,
      MailTemplatePathConfig templatePaths,
      MailTemplatePlaceholdersConfig templatePlaceholders,
      Mailer defaultMailer,
      @MailerName("ar") Mailer arMailer,
      @MailerName("pnpg") Mailer pnpgMailer) {
    this(
        tenantRegistry,
        property -> config.getOptionalValue(property, String.class),
        templatePaths,
        templatePlaceholders,
        defaultMailer,
        Map.of("AR", arMailer, "PNPG", pnpgMailer));
  }

  TenantMailSettings(
      TenantRegistry tenantRegistry,
      Function<String, Optional<String>> configLookup,
      MailTemplatePathConfig templatePaths,
      MailTemplatePlaceholdersConfig templatePlaceholders,
      Mailer defaultMailer,
      Map<String, Mailer> tenantMailers) {
    this.tenantRegistry = tenantRegistry;
    this.configLookup = configLookup;
    this.templatePaths = templatePaths;
    this.templatePlaceholders = templatePlaceholders;
    this.defaultMailer = defaultMailer;
    this.tenantMailers = tenantMailers;
  }

  static String property(String key, String tenant) {
    return PROPERTY_PREFIX + key + "." + tenant.toLowerCase(Locale.ROOT);
  }

  static String mailerProperty(String tenant, String key) {
    return "quarkus.mailer." + tenant.toLowerCase(Locale.ROOT) + "." + key;
  }

  @PostConstruct
  void initialize() {
    Set<String> tenants = tenantRegistry.supportedTenantIds();
    if (tenants.size() == 1) {
      singleTenantSettings = singleTenantSettings();
      settingsByTenant = Map.of();
      LOGGER.info("Single tenant {}: mails use the global settings and the default mailer", tenants);
      return;
    }
    Map<String, MailSettings> settings = new HashMap<>();
    for (String tenant : tenants) {
      MailSettings tenantSettings = tenantSettings(tenant);
      settings.put(tenant, tenantSettings);
      LOGGER.info(
          "Tenant {} mail settings: emailServiceAvailable={}, logoEnable={},"
              + " persistUsersSendMail={}",
          tenant,
          tenantSettings.emailServiceAvailable(),
          tenantSettings.logoEnable(),
          tenantSettings.persistUsersSendMail());
    }
    settingsByTenant = Map.copyOf(settings);
  }

  /** False on single-tenant stacks, where the global settings are used. */
  public boolean tenantSpecific() {
    return !settingsByTenant.isEmpty();
  }

  /**
   * Settings of the execution tenant.
   *
   * @throws IllegalArgumentException if several tenants are supported and no tenant context is open
   */
  public MailSettings current() {
    if (singleTenantSettings != null) {
      return singleTenantSettings;
    }
    String tenant = tenantRegistry.normalizeTenantId(TenantContext.requiredTenant());
    MailSettings settings = settingsByTenant.get(tenant);
    if (settings == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenant);
    }
    return settings;
  }

  private MailSettings singleTenantSettings() {
    return new MailSettings(
        defaultMailer,
        configLookup.apply(LEGACY_SENDER).orElse(null),
        configLookup.apply(LEGACY_NOTIFICATION_ADMIN_EMAIL).orElse(null),
        legacyFlag(LEGACY_EMAIL_SERVICE_AVAILABLE),
        legacyFlag(LEGACY_LOGO_ENABLE),
        legacyFlag(LEGACY_PERSIST_USERS_SEND_MAIL),
        templatePaths,
        templatePlaceholders);
  }

  private MailSettings tenantSettings(String tenant) {
    Mailer mailer = tenantMailers.get(tenant);
    if (mailer == null) {
      throw new IllegalStateException(
          "No mailer for tenant "
              + tenant
              + ": add a @MailerName(\""
              + tenant.toLowerCase(Locale.ROOT)
              + "\") mailer to TenantMailSettings");
    }
    boolean emailServiceAvailable = flag(EMAIL_SERVICE_AVAILABLE, tenant);
    if (emailServiceAvailable) {
      requiredMailer(tenant, "username");
      requiredMailer(tenant, "password");
    }
    return new MailSettings(
        mailer,
        required(SENDER, tenant),
        required(NOTIFICATION_ADMIN_EMAIL, tenant),
        emailServiceAvailable,
        flag(LOGO_ENABLE, tenant),
        flag(PERSIST_USERS_SEND_MAIL, tenant),
        overriding(
            MailTemplatePathConfig.class,
            templatePaths,
            tenantValues(TEMPLATE_PATH, TENANT_TEMPLATE_PATHS, tenant)),
        overriding(
            MailTemplatePlaceholdersConfig.class,
            templatePlaceholders,
            tenantValues(TEMPLATE_PLACEHOLDER, TENANT_PLACEHOLDERS, tenant)));
  }

  private Map<String, String> tenantValues(String group, List<String> keys, String tenant) {
    Map<String, String> values = new HashMap<>();
    keys.forEach(key -> values.put(methodName(key), required(group + key, tenant)));
    return values;
  }

  private boolean legacyFlag(String property) {
    return configLookup.apply(property).map(Boolean::parseBoolean).orElse(false);
  }

  private boolean flag(String key, String tenant) {
    String value = required(key, tenant).trim();
    if ("true".equalsIgnoreCase(value)) {
      return true;
    }
    if ("false".equalsIgnoreCase(value)) {
      return false;
    }
    throw new IllegalStateException(
        "Invalid mail setting " + property(key, tenant) + ": expected true or false");
  }

  private String required(String key, String tenant) {
    return requiredValue(
        property(key, tenant),
        "Missing mail setting " + key + " for tenant " + tenant);
  }

  private void requiredMailer(String tenant, String key) {
    requiredValue(
        mailerProperty(tenant, key),
        "Missing SMTP " + key + " for tenant " + tenant + " with the email service available");
  }

  private String requiredValue(String property, String message) {
    return configLookup
        .apply(property)
        .filter(value -> !value.isBlank())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    message + " (" + property + "): required when several tenants are supported"));
  }

  static String methodName(String key) {
    StringBuilder name = new StringBuilder();
    boolean upper = false;
    for (char c : key.toCharArray()) {
      if (c == '-') {
        upper = true;
      } else {
        name.append(upper ? Character.toUpperCase(c) : c);
        upper = false;
      }
    }
    return name.toString();
  }

  /**
   * View of a mail {@code @ConfigMapping} that returns the tenant value for the methods in {@code
   * overrides} and delegates every other method to the global mapping, so the code reading the
   * mapping (e.g. {@code OnboardingWorkflow#getEmailRegistrationPath}) is the same for every tenant.
   */
  static <T> T overriding(Class<T> mapping, T delegate, Map<String, String> overrides) {
    for (String method : overrides.keySet()) {
      try {
        mapping.getMethod(method);
      } catch (NoSuchMethodException e) {
        throw new IllegalStateException(mapping.getSimpleName() + " has no " + method, e);
      }
    }
    Map<String, String> values = Map.copyOf(overrides);
    Object view =
        Proxy.newProxyInstance(
            mapping.getClassLoader(),
            new Class<?>[] {mapping},
            (proxy, method, args) -> {
              if (method.getParameterCount() == 0 && values.containsKey(method.getName())) {
                return values.get(method.getName());
              }
              try {
                return method.invoke(delegate, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
    return mapping.cast(view);
  }
}
