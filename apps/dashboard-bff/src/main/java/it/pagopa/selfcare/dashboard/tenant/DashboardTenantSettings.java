package it.pagopa.selfcare.dashboard.tenant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import org.bouncycastle.asn1.pkcs.RSAPrivateKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.KeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPrivateCrtKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Resolves the dashboard-specific tenant settings (token exchange and Zendesk support) from the
 * {@code tokenExchange} and {@code support} sections of {@code tenant.registry.json}.
 * Every supported tenant is validated at startup.
 */
@Component
public class DashboardTenantSettings {

    private static final Pattern ENV_VAR_NAME = Pattern.compile("[A-Za-z_]\\w*");
    private static final String PRIVATE_KEY_HEADER_TEMPLATE = "-----BEGIN %s-----";
    private static final String PRIVATE_KEY_FOOTER_TEMPLATE = "-----END %s-----";

    private final TenantRegistry tenantRegistry;
    private final TenantContext tenantContext;
    private final Map<String, TokenExchangeSettings> tokenExchangeSettings;
    private final Map<String, SupportSettings> supportSettings;

    public DashboardTenantSettings(ObjectMapper objectMapper,
                                   Environment environment,
                                   TenantRegistry tenantRegistry,
                                   TenantContext tenantContext,
                                   @Value("${tenant.registry.json:{}}") String registryJson) {
        this.tenantRegistry = tenantRegistry;
        this.tenantContext = tenantContext;
        Map<String, DashboardTenantDefinition> definitions = parse(objectMapper, registryJson);
        Map<String, TokenExchangeSettings> tokenExchange = new HashMap<>();
        Map<String, SupportSettings> support = new HashMap<>();
        for (String tenantId : tenantRegistry.supportedTenantIds()) {
            DashboardTenantDefinition definition = definitions.get(tenantId);
            if (definition == null) {
                throw new IllegalStateException("Missing dashboard configuration for tenant " + tenantId);
            }
            tokenExchange.put(tenantId, resolveTokenExchange(environment, tenantId, definition.tokenExchange()));
            support.put(tenantId, resolveSupport(environment, tenantId, definition.support()));
        }
        this.tokenExchangeSettings = Map.copyOf(tokenExchange);
        this.supportSettings = Map.copyOf(support);
    }

    public TokenExchangeSettings tokenExchange() {
        return tokenExchange(tenantContext.requiredTenantId());
    }

    public TokenExchangeSettings tokenExchange(String tenantId) {
        return tokenExchangeSettings.get(tenantRegistry.normalizeAndValidate(tenantId));
    }

    public SupportSettings support() {
        return support(tenantContext.requiredTenantId());
    }

    public SupportSettings support(String tenantId) {
        return supportSettings.get(tenantRegistry.normalizeAndValidate(tenantId));
    }

    private static Map<String, DashboardTenantDefinition> parse(ObjectMapper objectMapper, String registryJson) {
        try {
            Map<String, DashboardTenantDefinition> parsed =
                    objectMapper.readValue(registryJson, new TypeReference<>() {});
            Map<String, DashboardTenantDefinition> normalized = new HashMap<>();
            parsed.forEach((tenantId, definition) ->
                    normalized.put(tenantId.trim().toUpperCase(Locale.ROOT), definition));
            return normalized;
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid tenant registry configuration", exception);
        }
    }

    private static TokenExchangeSettings resolveTokenExchange(
            Environment environment, String tenantId, DashboardTenantDefinition.TokenExchangeDefinition definition) {
        if (definition == null) {
            throw new IllegalStateException("Missing token exchange configuration for tenant " + tenantId);
        }
        String privateKey = requiredSecret(environment, definition.privateKeyEnvVar(), tenantId, "token exchange private key");
        return new TokenExchangeSettings(
                required(definition.issuer(), tenantId, "token exchange issuer"),
                parsePrivateKey(privateKey, tenantId),
                requiredSecret(environment, definition.kidEnvVar(), tenantId, "token exchange kid"),
                required(definition.billingUrl(), tenantId, "token exchange billing URL"),
                required(definition.billingAudience(), tenantId, "token exchange billing audience"));
    }

    private static SupportSettings resolveSupport(
            Environment environment, String tenantId, DashboardTenantDefinition.SupportDefinition definition) {
        if (definition == null) {
            throw new IllegalStateException("Missing support configuration for tenant " + tenantId);
        }
        return new SupportSettings(
                requiredSecret(environment, definition.apiKeyEnvVar(), tenantId, "support API key"),
                required(definition.redirectUri(), tenantId, "support redirect URI"),
                required(definition.organization(), tenantId, "support organization"));
    }

    private static String required(String value, String tenantId, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + name + " for tenant " + tenantId);
        }
        return value.trim();
    }

    private static String requiredSecret(Environment environment, String envVarName, String tenantId, String name) {
        if (envVarName == null || !ENV_VAR_NAME.matcher(envVarName).matches()) {
            throw new IllegalStateException("Invalid " + name + " environment variable reference for tenant " + tenantId);
        }
        String value = environment.getProperty(envVarName);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + name + " environment variable " + envVarName + " for tenant " + tenantId);
        }
        return value.trim();
    }

    private static PrivateKey parsePrivateKey(String signingKey, String tenantId) {
        try {
            boolean isRsa = signingKey.contains("RSA");
            String privateKeyEnvelopName = (isRsa ? "RSA " : "") + "PRIVATE KEY";
            String privateKeyPEM = signingKey
                    .replace("\r", "")
                    .replace("\n", "")
                    .replace(String.format(PRIVATE_KEY_HEADER_TEMPLATE, privateKeyEnvelopName), "")
                    .replace(String.format(PRIVATE_KEY_FOOTER_TEMPLATE, privateKeyEnvelopName), "");

            byte[] encoded = Base64.getDecoder().decode(privateKeyPEM);

            KeySpec keySpec;
            if (isRsa) {
                RSAPrivateKey rsaPrivateKey = RSAPrivateKey.getInstance(encoded);
                keySpec = new RSAPrivateCrtKeySpec(
                        rsaPrivateKey.getModulus(),
                        rsaPrivateKey.getPublicExponent(),
                        rsaPrivateKey.getPrivateExponent(),
                        rsaPrivateKey.getPrime1(),
                        rsaPrivateKey.getPrime2(),
                        rsaPrivateKey.getExponent1(),
                        rsaPrivateKey.getExponent2(),
                        rsaPrivateKey.getCoefficient());
            } else {
                keySpec = new PKCS8EncodedKeySpec(encoded);
            }
            return KeyFactory.getInstance("RSA").generatePrivate(keySpec);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid token exchange private key for tenant " + tenantId, exception);
        }
    }

    public record TokenExchangeSettings(String issuer,
                                        PrivateKey signingKey,
                                        String kid,
                                        String billingUrl,
                                        String billingAudience) {
        @Override
        public String toString() {
            return "TokenExchangeSettings[issuer=" + issuer
                    + ", billingUrl=" + billingUrl
                    + ", billingAudience=" + billingAudience + "]";
        }
    }

    public record SupportSettings(String apiKey, String redirectUri, String organization) {
        @Override
        public String toString() {
            return "SupportSettings[redirectUri=" + redirectUri + ", organization=" + organization + "]";
        }
    }
}
