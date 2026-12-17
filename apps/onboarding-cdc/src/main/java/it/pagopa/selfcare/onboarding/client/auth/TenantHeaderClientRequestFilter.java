package it.pagopa.selfcare.onboarding.client.auth;

import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;

/**
 * Sends the deployment tenant as {@code X-Tenant-Id}. It runs before
 * {@code MachineTokenRequestFilter}, which reads this header to request the tenant's service token.
 */
@ApplicationScoped
@Priority(Priorities.USER)
public class TenantHeaderClientRequestFilter implements ClientRequestFilter {

    private final TenantContext tenantContext;

    public TenantHeaderClientRequestFilter(TenantContext tenantContext) {
        this.tenantContext = tenantContext;
    }

    @Override
    public void filter(ClientRequestContext requestContext) {
        requestContext.getHeaders().putSingle(TenantContext.TENANT_HEADER, tenantContext.tenant());
    }
}