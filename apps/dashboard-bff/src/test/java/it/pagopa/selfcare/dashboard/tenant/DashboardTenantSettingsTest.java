package it.pagopa.selfcare.dashboard.tenant;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.UnknownTenantException;
import it.pagopa.selfcare.commons.tenant.UnresolvedTenantException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.ResourceUtils;

import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.*;

class DashboardTenantSettingsTest {

    private static final String REGISTRY_JSON = """
            {
              "AR": {
                "jwt": {"publicKeyEnvVar": "JWT_PUBLIC_KEY_AR"},
                "tokenExchange": {
                  "issuer": "https://dev.selfcare.pagopa.it",
                  "privateKeyEnvVar": "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR",
                  "kidEnvVar": "JWT_TOKEN_EXCHANGE_KID_AR",
                  "billingUrl": "https://billing/ar",
                  "billingAudience": "billing-ar"
                },
                "support": {
                  "apiKeyEnvVar": "SUPPORT_API_KEY_AR",
                  "redirectUri": "https://selfcare.assistenza.pagopa.it/hc/it/requests/new",
                  "organization": "_users_hc_selfcare"
                }
              },
              "pnpg": {
                "jwt": {"publicKeyEnvVar": "JWT_PUBLIC_KEY_PNPG"},
                "tokenExchange": {
                  "issuer": "https://pnpg.dev.selfcare.pagopa.it",
                  "privateKeyEnvVar": "JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG",
                  "kidEnvVar": "JWT_TOKEN_EXCHANGE_KID_PNPG",
                  "billingUrl": "https://billing/pnpg",
                  "billingAudience": "billing-pnpg"
                },
                "support": {
                  "apiKeyEnvVar": "SUPPORT_API_KEY_PNPG",
                  "redirectUri": "https://send.assistenza.pagopa.it/hc/it/requests/new",
                  "organization": "_users_hc_send"
                }
              }
            }
            """;

    private final TenantContext tenantContext = new TenantContext();
    private MockEnvironment environment;

    @BeforeEach
    void setUp() throws Exception {
        environment = new MockEnvironment()
                .withProperty("tenant.mongodb.required", "false")
                .withProperty("JWT_PUBLIC_KEY_AR", "public-ar")
                .withProperty("JWT_PUBLIC_KEY_PNPG", "public-pnpg")
                .withProperty("JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR", readKey("PKCS8key.pem"))
                .withProperty("JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG", readKey("PKCS1Key.pem"))
                .withProperty("JWT_TOKEN_EXCHANGE_KID_AR", "kid-ar")
                .withProperty("JWT_TOKEN_EXCHANGE_KID_PNPG", "kid-pnpg")
                .withProperty("SUPPORT_API_KEY_AR", "support-secret-ar")
                .withProperty("SUPPORT_API_KEY_PNPG", "support-secret-pnpg");
    }

    @AfterEach
    void tearDown() {
        tenantContext.clear();
    }

    @Test
    void resolvesSettingsOfCurrentTenant() {
        DashboardTenantSettings settings = settings(REGISTRY_JSON, "AR,PNPG");

        tenantContext.setTenantId("PNPG");
        assertEquals("https://pnpg.dev.selfcare.pagopa.it", settings.tokenExchange().issuer());
        assertEquals("kid-pnpg", settings.tokenExchange().kid());
        assertEquals("https://billing/pnpg", settings.tokenExchange().billingUrl());
        assertEquals("billing-pnpg", settings.tokenExchange().billingAudience());
        assertEquals("RSA", settings.tokenExchange().signingKey().getAlgorithm());
        assertEquals("support-secret-pnpg", settings.support().apiKey());
        assertEquals("_users_hc_send", settings.support().organization());
        assertEquals("https://send.assistenza.pagopa.it/hc/it/requests/new", settings.support().redirectUri());

        tenantContext.setTenantId("AR");
        assertEquals("https://dev.selfcare.pagopa.it", settings.tokenExchange().issuer());
        assertEquals("_users_hc_selfcare", settings.support().organization());
        assertEquals("kid-ar", settings.tokenExchange("ar").kid());
    }

    @Test
    void onlyValidatesSupportedTenants() {
        environment.setProperty("SUPPORT_API_KEY_PNPG", "");

        DashboardTenantSettings settings = settings(REGISTRY_JSON, "AR");

        assertEquals("support-secret-ar", settings.support("AR").apiKey());
        assertThrows(UnknownTenantException.class, () -> settings.support("PNPG"));
    }

    @Test
    void requiresResolvedTenant() {
        DashboardTenantSettings settings = settings(REGISTRY_JSON, "AR");

        assertThrows(UnresolvedTenantException.class, settings::tokenExchange);
        assertThrows(UnresolvedTenantException.class, settings::support);
    }

    @Test
    void failsWhenDashboardSectionsAreMissing() {
        String registryJson = """
                {"AR":{"jwt":{"publicKeyEnvVar":"JWT_PUBLIC_KEY_AR"}}}
                """;

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> settings(registryJson, "AR"));

        assertEquals("Missing token exchange configuration for tenant AR", exception.getMessage());
    }

    @Test
    void failsWithoutExposingSecretsWhenSecretIsMissing() {
        environment.setProperty("JWT_TOKEN_EXCHANGE_KID_PNPG", " ");

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> settings(REGISTRY_JSON, "AR,PNPG"));

        assertEquals("Missing token exchange kid environment variable JWT_TOKEN_EXCHANGE_KID_PNPG for tenant PNPG",
                exception.getMessage());
    }

    @Test
    void failsWhenEnvironmentVariableReferenceIsInvalid() {
        String registryJson = REGISTRY_JSON.replace("\"SUPPORT_API_KEY_AR\"", "\"SUPPORT-API-KEY\"");

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> settings(registryJson, "AR"));

        assertEquals("Invalid support API key environment variable reference for tenant AR", exception.getMessage());
    }

    @Test
    void failsWhenPrivateKeyIsInvalid() {
        environment.setProperty("JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR", "not-a-key");

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> settings(REGISTRY_JSON, "AR"));

        assertEquals("Invalid token exchange private key for tenant AR", exception.getMessage());
    }

    @Test
    void failsWhenRequiredValueIsBlank() {
        String registryJson = REGISTRY_JSON.replace("\"_users_hc_selfcare\"", "\" \"");

        IllegalStateException exception = assertThrows(IllegalStateException.class, () -> settings(registryJson, "AR"));

        assertEquals("Missing support organization for tenant AR", exception.getMessage());
    }

    @Test
    void failsWhenRegistryIsNotValidJson() {
        TenantRegistry registry = registry(REGISTRY_JSON, "AR");
        ObjectMapper objectMapper = new ObjectMapper();

        assertThrows(IllegalStateException.class,
                () -> new DashboardTenantSettings(objectMapper, environment, registry, tenantContext, "{invalid"));
    }

    @Test
    void doesNotExposeSecretsInToString() {
        DashboardTenantSettings settings = settings(REGISTRY_JSON, "AR");

        assertFalse(settings.support("AR").toString().contains("support-secret-ar"));
        assertFalse(settings.tokenExchange("AR").toString().contains("kid-ar"));
    }

    private DashboardTenantSettings settings(String registryJson, String supportedTenants) {
        return new DashboardTenantSettings(
                new ObjectMapper(), environment, registry(registryJson, supportedTenants), tenantContext, registryJson);
    }

    private TenantRegistry registry(String registryJson, String supportedTenants) {
        TenantRegistry registry = new TenantRegistry(new ObjectMapper(), environment, registryJson, supportedTenants, "");
        registry.initialize();
        return registry;
    }

    private static String readKey(String fileName) throws Exception {
        return Files.readString(ResourceUtils.getFile("classpath:certs/" + fileName).toPath());
    }
}
