package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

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
                .withProperty("onboarding-bff.tenant-routing.PNPG.ms-product-api", "http://product-pnpg")
                .withProperty("onboarding-bff.tenant-routing.PNPG.ms-user-api", "${MS_USER_URL_PNPG:}")
                .withProperty("onboarding-bff.tenant-routing.PNPG.iam", " ");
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

    @Test
    void doesNotRetargetWhenOverrideIsBlank() {
        tenantContext.setTenantId("PNPG");
        RequestTemplate userTemplate = spy(template("ms-user-api"));
        RequestTemplate iamTemplate = spy(template("iam"));

        TenantRoutingInterceptor interceptor = interceptor();
        interceptor.apply(userTemplate);
        interceptor.apply(iamTemplate);

        verify(userTemplate, never()).target(anyString());
        verify(iamTemplate, never()).target(anyString());
        assertEquals("/path", userTemplate.url());
        assertEquals("/path", iamTemplate.url());
    }
}
