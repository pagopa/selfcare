package it.pagopa.selfcare.onboarding.context;

import com.microsoft.azure.functions.ExecutionContext;
import com.microsoft.azure.functions.HttpRequestMessage;
import java.util.Map;
import java.util.Objects;

/** Reads the tenant of an HTTP trigger and opens the {@link TenantContext} with it. */
public final class HttpTenantContext {

    private HttpTenantContext() {}

    /**
     * The Azure Functions host lowercases HTTP header names, so the lookup must be case-insensitive.
     */
    public static String tenantHeader(HttpRequestMessage<?> request) {
        Map<String, String> headers = request.getHeaders();
        if (headers == null) {
            return null;
        }
        return headers.entrySet().stream()
                .filter(entry -> TenantContext.TENANT_HEADER.equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    public static TenantContext.Scope open(HttpRequestMessage<?> request, ExecutionContext context) {
        String header = tenantHeader(request);
        if (header == null) {
            throw new IllegalArgumentException("Tenant context is required");
        }
        String tenant = TenantContext.resolve(header);
        context.getLogger().info(() -> "Function request tenant=" + tenant);

        return TenantContext.open(tenant);
    }
}
