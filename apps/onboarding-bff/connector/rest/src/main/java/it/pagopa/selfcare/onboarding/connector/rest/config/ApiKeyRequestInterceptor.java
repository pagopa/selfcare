package it.pagopa.selfcare.onboarding.connector.rest.config;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

// Runs first so that TenantUserRegistryApiKeyInterceptor can replace the key per tenant.
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiKeyRequestInterceptor implements RequestInterceptor {

    private final String apiKey;

    public ApiKeyRequestInterceptor(String apiKey) {
        this.apiKey = apiKey;
    }

    @Override
    public void apply(RequestTemplate template) {
        template.header("x-api-key", apiKey);
    }
}