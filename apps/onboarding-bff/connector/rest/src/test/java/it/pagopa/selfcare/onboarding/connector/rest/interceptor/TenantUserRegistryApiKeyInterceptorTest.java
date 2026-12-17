package it.pagopa.selfcare.onboarding.connector.rest.interceptor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import feign.Target;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.onboarding.connector.rest.config.ApiKeyRequestInterceptor;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.mock.env.MockEnvironment;

class TenantUserRegistryApiKeyInterceptorTest {

  private static final String AR_KEY = "ar-key";
  private static final String PNPG_KEY = "pnpg-key";

  private final TenantContext tenantContext = new TenantContext();

  @AfterEach
  void tearDown() {
    tenantContext.clear();
  }

  private RequestTemplate template(String serviceName) {
    return new RequestTemplate()
        .feignTarget(new Target.HardCodedTarget<>(Object.class, serviceName, "http://default"))
        .header(TenantUserRegistryApiKeyInterceptor.API_KEY_HEADER, AR_KEY);
  }

  private TenantUserRegistryApiKeyInterceptor interceptor() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("rest-client.user-registry.serviceCode", "user-registry")
            .withProperty("onboarding-bff.user-registry.api-key.PNPG", PNPG_KEY)
            .withProperty("onboarding-bff.user-registry.api-key.AR", "${USERVICE_USER_REGISTRY_API_KEY_AR:}");
    return new TenantUserRegistryApiKeyInterceptor(tenantContext, environment);
  }

  private List<String> apiKeys(RequestTemplate template) {
    return new ArrayList<>(template.headers().get(TenantUserRegistryApiKeyInterceptor.API_KEY_HEADER));
  }

  @Test
  void replacesTheApiKeyOfUserRegistryForTheValidatedTenant() {
    tenantContext.setTenantId("PNPG");
    RequestTemplate template = template("user-registry");

    interceptor().apply(template);

    assertEquals(List.of(PNPG_KEY), apiKeys(template));
  }

  @Test
  void keepsTheDeploymentApiKeyWhenTheTenantKeyIsBlank() {
    tenantContext.setTenantId("AR");
    RequestTemplate template = template("user-registry");

    interceptor().apply(template);

    assertEquals(List.of(AR_KEY), apiKeys(template));
  }

  @Test
  void keepsTheDeploymentApiKeyWithoutTenant() {
    RequestTemplate template = template("user-registry");

    interceptor().apply(template);

    assertEquals(List.of(AR_KEY), apiKeys(template));
  }

  @Test
  void doesNotTouchOtherClients() {
    tenantContext.setTenantId("PNPG");
    RequestTemplate template = template("ms-user-api");

    interceptor().apply(template);

    assertEquals(List.of(AR_KEY), apiKeys(template));
  }

  @Test
  void runsAfterTheDeploymentApiKeyInterceptor() {
    tenantContext.setTenantId("PNPG");
    List<RequestInterceptor> interceptors =
        new ArrayList<>(List.of(interceptor(), new ApiKeyRequestInterceptor(AR_KEY)));
    AnnotationAwareOrderComparator.sort(interceptors);
    RequestTemplate template =
        new RequestTemplate()
            .feignTarget(new Target.HardCodedTarget<>(Object.class, "user-registry", "http://default"));

    interceptors.forEach(interceptor -> interceptor.apply(template));

    assertEquals(List.of(PNPG_KEY), apiKeys(template));
  }
}
