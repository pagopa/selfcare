package it.pagopa.selfcare.dashboard.config;

import it.pagopa.selfcare.commons.tenant.TenantConfiguration;
import it.pagopa.selfcare.commons.tenant.storage.TenantStorageConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.PropertySource;

/**
 * Tenant registry wiring. The property source is declared before the imports so that
 * {@code tenant.storage.enabled} is visible when {@link TenantStorageConfiguration} is evaluated.
 */
@Configuration
@PropertySource("classpath:config/tenant-config.properties")
@Import({TenantConfiguration.class, TenantStorageConfiguration.class})
public class DashboardTenantConfig {
}
