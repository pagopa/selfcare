package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Optional per-tenant PDV (user-registry) API key, configured as {@code
 * onboarding-bff.user-registry.api-key.<TENANT>=<key>}. When the validated tenant has a non-blank
 * key, the {@code x-api-key} header of the user-registry client is replaced; otherwise the
 * deployment key ({@code rest-client.user-registry.apiKey}) is kept.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class TenantUserRegistryApiKeyInterceptor implements RequestInterceptor {

  static final String PREFIX = "onboarding-bff.user-registry.api-key";
  static final String API_KEY_HEADER = "x-api-key";
  static final String SERVICE_CODE_PROPERTY = "rest-client.user-registry.serviceCode";
  static final String DEFAULT_SERVICE_CODE = "user-registry";

  private final TenantContext tenantContext;
  private final String serviceCode;
  private final Map<String, String> apiKeys;

  public TenantUserRegistryApiKeyInterceptor(TenantContext tenantContext, Environment environment) {
    this.tenantContext = tenantContext;
    this.serviceCode = environment.getProperty(SERVICE_CODE_PROPERTY, DEFAULT_SERVICE_CODE);
    this.apiKeys = new HashMap<>();
    Binder.get(environment)
        .bind(PREFIX, Bindable.mapOf(String.class, String.class))
        .orElse(Map.of())
        .forEach(
            (tenantId, apiKey) -> {
              if (StringUtils.hasText(apiKey)) {
                apiKeys.put(tenantId.toUpperCase(Locale.ROOT), apiKey);
              }
            });
  }

  @Override
  public void apply(RequestTemplate template) {
    if (apiKeys.isEmpty()
        || template.feignTarget() == null
        || !serviceCode.equals(template.feignTarget().name())) {
      return;
    }
    tenantContext
        .tenantId()
        .map(tenantId -> apiKeys.get(tenantId.toUpperCase(Locale.ROOT)))
        .ifPresent(
            apiKey -> {
              template.removeHeader(API_KEY_HEADER);
              template.header(API_KEY_HEADER, apiKey);
            });
  }
}
