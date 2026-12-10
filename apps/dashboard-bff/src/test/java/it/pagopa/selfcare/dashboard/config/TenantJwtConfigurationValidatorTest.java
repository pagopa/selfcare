package it.pagopa.selfcare.dashboard.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class TenantJwtConfigurationValidatorTest {

    @Test
    void rejectsSupportedTenantWithoutJwtDefinition() {
        TenantRegistry registry = registry(environment(), """
                {"AR":{"storages":{}},"PNPG":{"jwt":{"publicKeyEnvVar":"JWT_PUBLIC_KEY_PNPG"}}}
                """, "AR,PNPG");

        TenantJwtConfigurationValidator validator = new TenantJwtConfigurationValidator(registry);
        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                validator::validateTenantKeys);

        assertEquals("Missing JWT verification key configuration for tenant AR", exception.getMessage());
        new ApplicationContextRunner()
                .withBean(TenantRegistry.class, () -> registry)
                .withBean(TenantJwtConfigurationValidator.class)
                .run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void acceptsEverySupportedTenantWithResolvableKey() {
        TenantRegistry registry = registry(environment(), """
                {"AR":{"jwt":{"publicKeyEnvVar":"JWT_PUBLIC_KEY_AR"}},
                 "PNPG":{"jwt":{"publicKeyEnvVar":"JWT_PUBLIC_KEY_PNPG"}}}
                """, "AR,PNPG");

        assertDoesNotThrow(() -> new TenantJwtConfigurationValidator(registry).validateTenantKeys());
    }

    private static MockEnvironment environment() {
        return new MockEnvironment()
                .withProperty("tenant.mongodb.required", "false")
                .withProperty("JWT_PUBLIC_KEY_AR", "ar-key")
                .withProperty("JWT_PUBLIC_KEY_PNPG", "pnpg-key");
    }

    private static TenantRegistry registry(MockEnvironment environment, String registryJson, String supportedTenants) {
        TenantRegistry registry = new TenantRegistry(new ObjectMapper(), environment, registryJson, supportedTenants, "");
        registry.initialize();
        return registry;
    }
}
