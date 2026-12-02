package it.pagopa.selfcare.dashboard.interceptor;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;

public class UserRegistryAuthInterceptor implements RequestInterceptor {

    static final String API_KEY_HEADER = "x-api-key";

    private final TenantRegistry tenantRegistry;
    private final TenantContext tenantContext;

    public UserRegistryAuthInterceptor(TenantRegistry tenantRegistry, TenantContext tenantContext) {
        this.tenantRegistry = tenantRegistry;
        this.tenantContext = tenantContext;
    }

    @Override
    public void apply(RequestTemplate template) {
        template.removeHeader(API_KEY_HEADER);
        template.header(API_KEY_HEADER,
                tenantRegistry.userRegistryApiKey(tenantContext.requiredTenantId()));
    }
}
