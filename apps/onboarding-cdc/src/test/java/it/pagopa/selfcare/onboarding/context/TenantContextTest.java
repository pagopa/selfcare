package it.pagopa.selfcare.onboarding.context;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TenantContextTest {

    private static final Set<String> SUPPORTED = Set.of("AR", "PNPG");

    @Test
    void exposesConfiguredTenant() {
        assertEquals("AR", new TenantContext("AR", SUPPORTED).tenant());
    }

    @Test
    void rejectsUnsupportedOrMissingTenant() {
        assertThrows(IllegalStateException.class, () -> new TenantContext("UNKNOWN", SUPPORTED));
        assertThrows(IllegalStateException.class, () -> new TenantContext("", SUPPORTED));
        assertThrows(IllegalStateException.class, () -> new TenantContext(null, SUPPORTED));
    }

    @Test
    void tenantPropertyHasNoDefault() throws NoSuchMethodException {
        ConfigProperty tenant = TenantContext.class.getConstructor(String.class, Set.class)
                .getParameters()[0].getAnnotation(ConfigProperty.class);

        assertEquals("onboarding-cdc.tenant", tenant.name());
        assertEquals(ConfigProperty.UNCONFIGURED_VALUE, tenant.defaultValue());
    }
}