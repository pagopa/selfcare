package it.pagopa.selfcare.onboarding.client.auth;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@QuarkusTest
class TenantHeaderClientRequestFilterTest {

    @Inject
    TenantHeaderClientRequestFilter tenantFilter;

    @Inject
    FunctionKeyClientRequestFilter functionKeyFilter;

    @Test
    void sendsDeploymentTenantWithoutAuthorization() {
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();

        tenantFilter.filter(requestContext(headers));

        assertEquals(List.of("PNPG"), headers.get(TenantContext.TENANT_HEADER));
        assertNull(headers.get("Authorization"));
    }

    @Test
    void sendsFunctionKey() {
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();

        functionKeyFilter.filter(requestContext(headers));

        assertEquals(List.of("test-function-key"), headers.get("x-functions-key"));
    }

    private static ClientRequestContext requestContext(MultivaluedMap<String, Object> headers) {
        ClientRequestContext requestContext = mock(ClientRequestContext.class);
        when(requestContext.getHeaders()).thenReturn(headers);
        return requestContext;
    }
}