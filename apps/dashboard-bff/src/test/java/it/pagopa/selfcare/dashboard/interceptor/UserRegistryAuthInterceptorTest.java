package it.pagopa.selfcare.dashboard.interceptor;

import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.UnresolvedTenantException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Collection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserRegistryAuthInterceptorTest {

    private final TenantRegistry tenantRegistry = mock(TenantRegistry.class);
    private final TenantContext tenantContext = new TenantContext();
    private final UserRegistryAuthInterceptor interceptor =
            new UserRegistryAuthInterceptor(tenantRegistry, tenantContext);

    @AfterEach
    void tearDown() {
        tenantContext.clear();
    }

    @Test
    void setsApiKeyOfCurrentTenant() {
        tenantContext.setTenantId("PNPG");
        when(tenantRegistry.userRegistryApiKey("PNPG")).thenReturn("pnpg-key");
        RequestTemplate template = new RequestTemplate();
        template.header("x-api-key", "static-key");

        interceptor.apply(template);

        Collection<String> apiKeys = template.headers().get("x-api-key");
        assertEquals(1, apiKeys.size());
        assertEquals("pnpg-key", apiKeys.iterator().next());
    }

    @Test
    void failsWhenTenantIsNotResolved() {
        RequestTemplate template = new RequestTemplate();

        assertThrows(UnresolvedTenantException.class, () -> interceptor.apply(template));
    }
}
