package it.pagopa.selfcare.onboarding.context;

import io.quarkus.runtime.Startup;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Set;

/**
 * Tenant of this deployment. Each CDC deployment watches the database of a single tenant and the
 * change events carry no tenant, so the tenant is mandatory configuration: startup fails when it is
 * missing or not supported.
 */
@Startup
@ApplicationScoped
public class TenantContext {

    public static final String TENANT_HEADER = "X-Tenant-Id";

    private final String tenant;

    public TenantContext(@ConfigProperty(name = "onboarding-cdc.tenant") String tenant,
                         @ConfigProperty(name = "onboarding-cdc.tenant.supported-tenants") Set<String> supportedTenants) {
        if (tenant == null || !supportedTenants.contains(tenant)) {
            throw new IllegalStateException("onboarding-cdc.tenant must be one of " + supportedTenants);
        }
        this.tenant = tenant;
    }

    public String tenant() {
        return tenant;
    }
}