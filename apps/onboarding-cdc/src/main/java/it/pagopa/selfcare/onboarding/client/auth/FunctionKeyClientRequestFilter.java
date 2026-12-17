package it.pagopa.selfcare.onboarding.client.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Sends the Azure Function key to onboarding-functions; the service token is added separately. */
@ApplicationScoped
public class FunctionKeyClientRequestFilter implements ClientRequestFilter {

    private final String functionKey;

    public FunctionKeyClientRequestFilter(
            @ConfigProperty(name = "onboarding-cdc.onboarding-functions-api-key") String functionKey) {
        this.functionKey = functionKey;
    }

    @Override
    public void filter(ClientRequestContext requestContext) {
        requestContext.getHeaders().putSingle("x-functions-key", functionKey);
    }
}