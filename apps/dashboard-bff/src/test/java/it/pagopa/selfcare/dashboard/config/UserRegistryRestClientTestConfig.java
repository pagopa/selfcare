package it.pagopa.selfcare.dashboard.config;

import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.dashboard.config.restclient.UserRegistryRestClientConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@TestConfiguration
@Import(UserRegistryRestClientConfig.class)
public class UserRegistryRestClientTestConfig {

    static final String TEST_TENANT = "AR";

    @Bean
    TenantContext tenantContext() {
        return new TenantContext() {
            @Override
            public String requiredTenantId() {
                return TEST_TENANT;
            }
        };
    }

    @Bean
    TenantRegistry tenantRegistry() {
        TenantRegistry tenantRegistry = mock(TenantRegistry.class);
        when(tenantRegistry.userRegistryApiKey(TEST_TENANT)).thenReturn("test-api-key");
        return tenantRegistry;
    }
}
