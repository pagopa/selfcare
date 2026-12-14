package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import feign.RequestTemplate;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import java.util.Collection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class TenantHeaderInterceptorTest {

    private TenantContext tenantContext;
    private TenantHeaderInterceptor interceptor;

    @BeforeEach
    void setUp() {
        tenantContext = new TenantContext();
        interceptor = new TenantHeaderInterceptor(tenantContext);
    }

    @AfterEach
    void tearDown() {
        tenantContext.clear();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void propagatesValidatedTenant() {
        tenantContext.setTenantId("pnpg");
        RequestTemplate template = new RequestTemplate();

        interceptor.apply(template);

        Collection<String> tenantHeaders = template.headers().get("X-Tenant-Id");
        assertEquals(1, tenantHeaders.size());
        assertEquals("PNPG", tenantHeaders.iterator().next());
    }

    @Test
    void ignoresTenantHeaderOfIncomingRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Tenant-Id", "PNPG");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        tenantContext.setTenantId("AR");
        RequestTemplate template = new RequestTemplate();

        interceptor.apply(template);

        assertEquals("AR", template.headers().get("X-Tenant-Id").iterator().next());
    }

    @Test
    void replacesTenantHeaderAlreadyOnOutgoingRequest() {
        tenantContext.setTenantId("AR");
        RequestTemplate template = new RequestTemplate().header("X-Tenant-Id", "PNPG");

        interceptor.apply(template);

        Collection<String> tenantHeaders = template.headers().get("X-Tenant-Id");
        assertEquals(1, tenantHeaders.size());
        assertEquals("AR", tenantHeaders.iterator().next());
    }

    @Test
    void doesNotAddTenantHeaderWhenTenantIsUnavailable() {
        RequestTemplate template = new RequestTemplate();

        interceptor.apply(template);

        assertNull(template.headers().get("X-Tenant-Id"));
    }
}
