package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.ResolvableType;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Optional per-tenant routing of the internal services. Overrides are configured as
 * {@code onboarding-bff.tenant-routing.<TENANT>.<serviceCode>=<base-url>}; without an override the
 * client keeps the base URL of the deployment ({@code rest-client.*.base-url}). A blank override
 * (e.g. an unset {@code ${MS_*_URL_PNPG:}} placeholder) is ignored.
 */
@Component
public class TenantRoutingInterceptor implements RequestInterceptor {

  static final String PREFIX = "onboarding-bff.tenant-routing";

  private final TenantContext tenantContext;
  private final Map<String, Map<String, String>> routes;

  public TenantRoutingInterceptor(TenantContext tenantContext, Environment environment) {
    this.tenantContext = tenantContext;
    Map<String, Map<String, String>> bound =
        Binder.get(environment)
            .bind(
                PREFIX,
                Bindable.<Map<String, Map<String, String>>>of(
                    ResolvableType.forClassWithGenerics(
                        Map.class,
                        ResolvableType.forClass(String.class),
                        ResolvableType.forClassWithGenerics(Map.class, String.class, String.class))))
            .orElse(Map.of());
    this.routes = new HashMap<>();
    bound.forEach((tenantId, services) -> routes.put(tenantId.toUpperCase(Locale.ROOT), services));
  }

  @Override
  public void apply(RequestTemplate template) {
    if (routes.isEmpty() || template.feignTarget() == null) {
      return;
    }
    tenantContext
        .tenantId()
        .map(routes::get)
        .map(services -> services.get(template.feignTarget().name()))
        .filter(StringUtils::hasText)
        .ifPresent(template::target);
  }
}
