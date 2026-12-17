package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import org.springframework.stereotype.Component;

/**
 * Propagates to the called services the tenant validated against the JWT, never the raw incoming
 * header. Any tenant header already present on the outgoing request is replaced.
 */
@Component
public class TenantHeaderInterceptor implements RequestInterceptor {

  public static final String TENANT_HEADER = "X-Tenant-Id";

  private final TenantContext tenantContext;

  public TenantHeaderInterceptor(TenantContext tenantContext) {
    this.tenantContext = tenantContext;
  }

  @Override
  public void apply(RequestTemplate template) {
    template.removeHeader(TENANT_HEADER);
    tenantContext.tenantId().ifPresent(tenantId -> template.header(TENANT_HEADER, tenantId));
  }
}
