package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import feign.RequestTemplate;
import feign.Target;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class TenantRoutingInterceptorTest {

    private final TenantContext tenantContext = new TenantContext();

    @AfterEach
    void tearDown() {
        tenantContext.clear();
    }

    private RequestTemplate template(String serviceName) {
        return new RequestTemplate()
                .feignTarget(new Target.HardCodedTarget<>(Object.class, serviceName, "http://default"))
                .method(feign.Request.HttpMethod.GET)
                .uri("/path");
    }

    private TenantRoutingInterceptor interceptor() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("onboarding-bff.tenant-routing.AR.ms-product-api", "http://product-ar")
                .withProperty("onboarding-bff.tenant-routing.PNPG.ms-product-api", "http://product-pnpg");
        return new TenantRoutingInterceptor(tenantContext, environment);
    }

    @Test
    void routesToTheServiceOfTheValidatedTenant() {
        tenantContext.setTenantId("PNPG");
        RequestTemplate template = template("ms-product-api");

        interceptor().apply(template);

        assertEquals("http://product-pnpg/path", template.url());
    }

    @Test
    void routesArTenantToArService() {
        tenantContext.setTenantId("AR");
        RequestTemplate template = template("ms-product-api");

        interceptor().apply(template);

        assertEquals("http://product-ar/path", template.url());
    }

    @Test
    void keepsDefaultBaseUrlWhenNoOverrideIsConfigured() {
        tenantContext.setTenantId("AR");
        RequestTemplate template = template("ms-user-api");

        interceptor().apply(template);

        assertEquals("/path", template.url());
    }

    @Test
    void keepsDefaultBaseUrlWithoutTenant() {
        RequestTemplate template = template("ms-product-api");

        interceptor().apply(template);

        assertEquals("/path", template.url());
    }
}
