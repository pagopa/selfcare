package it.pagopa.selfcare.onboarding.client.auth;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/**
 * Forwards the validated tenant to clients that cannot register {@link AuthenticationPropagationHeadersFactory}
 * as {@code ClientHeadersFactory}, because the generator already registers its own one when the spec
 * declares security schemes (onboarding-functions authenticates with the function key).
 * It propagates both the validated tenant and the authenticated bearer token. A configured
 * technical token is used only when the invocation has no HTTP security context: the one of the
 * tenant ({@code onboarding-ms.jwt-bearer-token.<tenant>}) when set, otherwise the global one.
 */
@ApplicationScoped
public class TenantHeaderClientRequestFilter implements ClientRequestFilter {

    private static final String TENANT_HEADER = "X-Tenant-Id";
    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String FUNCTION_KEY_HEADER = "x-functions-key";
    static final String TECHNICAL_TOKEN_PROPERTY = "onboarding-ms.jwt-bearer-token";

    private final AuthenticationPropagationHeadersFactory headersFactory;
    private final Instance<JsonWebToken> jsonWebToken;
    private final Optional<String> technicalToken;
    private final String functionKey;
    private final Function<String, Optional<String>> tenantTechnicalToken;

    @Inject
    public TenantHeaderClientRequestFilter(
            AuthenticationPropagationHeadersFactory headersFactory,
            Instance<JsonWebToken> jsonWebToken,
            @ConfigProperty(name = TECHNICAL_TOKEN_PROPERTY)
            Optional<String> technicalToken,
            @ConfigProperty(name = "onboarding-ms.onboarding-functions-api-key")
            String functionKey,
            Config config) {
        this(headersFactory, jsonWebToken, technicalToken, functionKey,
                tenant -> config.getOptionalValue(
                        TECHNICAL_TOKEN_PROPERTY + "." + tenant.toLowerCase(Locale.ROOT), String.class));
    }

    TenantHeaderClientRequestFilter(
            AuthenticationPropagationHeadersFactory headersFactory,
            Instance<JsonWebToken> jsonWebToken,
            Optional<String> technicalToken,
            String functionKey,
            Function<String, Optional<String>> tenantTechnicalToken) {
        this.headersFactory = headersFactory;
        this.jsonWebToken = jsonWebToken;
        this.technicalToken = technicalToken;
        this.functionKey = functionKey;
        this.tenantTechnicalToken = tenantTechnicalToken;
    }

    @Override
    public void filter(ClientRequestContext requestContext) {
        MultivaluedMap<String, String> headers =
                headersFactory.update(new MultivaluedHashMap<>(), requestContext.getStringHeaders());
        List<String> tenant = headers.get(TENANT_HEADER);
        if (tenant != null) {
            requestContext.getHeaders().put(TENANT_HEADER, new ArrayList<>(tenant));
        }
        requestContext.getHeaders().putSingle(
                AUTHORIZATION_HEADER, "Bearer " + resolveBearerToken(headers.getFirst(TENANT_HEADER)));
        requestContext.getHeaders().putSingle(FUNCTION_KEY_HEADER, functionKey);
    }

    private String resolveBearerToken(String tenant) {
        try {
            if (jsonWebToken.isResolvable()) {
                String rawToken = jsonWebToken.get().getRawToken();
                if (rawToken != null && !rawToken.isBlank()) {
                    return rawToken;
                }
            }
        } catch (RuntimeException ignored) {
            // There is no active HTTP security context: use the technical token below.
        }
        return Optional.ofNullable(tenant)
                .filter(tenantId -> !tenantId.isBlank())
                .flatMap(tenantTechnicalToken)
                .filter(configuredToken -> !configuredToken.isBlank())
                .or(() -> technicalToken)
                .filter(configuredToken -> !configuredToken.isBlank())
                .orElseThrow(() ->
                        new IllegalStateException("No bearer token available for onboarding-functions"));
    }
}
