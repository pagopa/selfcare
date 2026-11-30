package it.pagopa.selfcare.dashboard.tenant;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Dashboard-specific sections of a tenant entry in {@code tenant.registry.json}.
 * The shared {@code TenantRegistry} ignores these sections; secrets are referenced by
 * environment variable name, never inlined.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DashboardTenantDefinition(
        @JsonProperty("tokenExchange") TokenExchangeDefinition tokenExchange,
        @JsonProperty("support") SupportDefinition support) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenExchangeDefinition(
            @JsonProperty("issuer") String issuer,
            @JsonProperty("privateKeyEnvVar") String privateKeyEnvVar,
            @JsonProperty("kidEnvVar") String kidEnvVar,
            @JsonProperty("billingUrl") String billingUrl,
            @JsonProperty("billingAudience") String billingAudience) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SupportDefinition(
            @JsonProperty("apiKeyEnvVar") String apiKeyEnvVar,
            @JsonProperty("redirectUri") String redirectUri,
            @JsonProperty("organization") String organization) {
    }
}
