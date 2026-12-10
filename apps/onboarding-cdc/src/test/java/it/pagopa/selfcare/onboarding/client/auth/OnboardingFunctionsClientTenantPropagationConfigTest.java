package it.pagopa.selfcare.onboarding.client.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.pagopa.selfcare.m2m.MachineTokenRequestFilter;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;
import org.eclipse.microprofile.rest.client.annotation.RegisterClientHeaders;
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider;
import org.junit.jupiter.api.Test;

/**
 * Pins how the generated clients authenticate: every call to onboarding-functions and registry-proxy
 * carries the deployment tenant ({@link TenantHeaderClientRequestFilter}) and a service token issued by
 * Auth for that tenant ({@link MachineTokenRequestFilter}, which reads {@code X-Tenant-Id}).
 * onboarding-functions also receives the function key. No static JWT is configured.
 */
class OnboardingFunctionsClientTenantPropagationConfigTest {

    private static final String FUNCTIONS_API_PACKAGE = "org.openapi.quarkus.onboarding_functions_json.api";
    private static final String REGISTRY_PROXY_API_PACKAGE = "org.openapi.quarkus.party_registry_proxy_json.api";
    private static final String MAIN_APPLICATION_PROPERTIES = "src/main/resources/application.properties";

    @Test
    void onboardingFunctionsClientsSendTenantFunctionKeyAndServiceToken() throws Exception {
        List<Class<?>> clients = generatedClients(FUNCTIONS_API_PACKAGE, "NotificationsApi");

        for (Class<?> client : clients) {
            List<Class<?>> providers = providers(client);
            assertTrue(providers.contains(TenantHeaderClientRequestFilter.class), client.getName());
            assertTrue(providers.contains(FunctionKeyClientRequestFilter.class), client.getName());
            assertTrue(providers.contains(MachineTokenRequestFilter.class), client.getName());
        }
    }

    @Test
    void registryProxyClientsSendTenantAndServiceTokenOnly() throws Exception {
        List<Class<?>> clients = generatedClients(REGISTRY_PROXY_API_PACKAGE, "OnboardingApi");

        for (Class<?> client : clients) {
            List<Class<?>> providers = providers(client);
            assertTrue(providers.contains(TenantHeaderClientRequestFilter.class), client.getName());
            assertTrue(providers.contains(MachineTokenRequestFilter.class), client.getName());
            assertFalse(providers.contains(FunctionKeyClientRequestFilter.class), client.getName());
            assertNull(client.getAnnotation(RegisterClientHeaders.class), client.getName());
        }
    }

    @Test
    void serviceTokenIsRequestedForTheDeploymentTenantOnly() throws IOException {
        Properties properties = mainApplicationProperties();

        assertEquals("${ONBOARDING_CDC_TENANT}", properties.getProperty("onboarding-cdc.tenant"));
        assertEquals("${onboarding-cdc.tenant}", properties.getProperty("selfcare.m2m.allowed-tenants"));
        assertEquals("true", properties.getProperty("selfcare.m2m.enabled"));
        assertNull(properties.getProperty("onboarding-cdc.jwt-bearer-token"));
        assertNull(properties.getProperty("onboarding-cdc.tenant.default-tenant"));
        assertEquals("false", properties.getProperty(
                "quarkus.openapi-generator.codegen.spec.onboarding_functions_json.enable-security-generation"));
        assertNotNull(properties.getProperty("onboarding-cdc.onboarding-functions-api-key"));
    }

    private static List<Class<?>> providers(Class<?> client) {
        return Arrays.stream(client.getAnnotationsByType(RegisterProvider.class))
                .<Class<?>>map(RegisterProvider::value)
                .toList();
    }

    // The test classpath shadows application.properties with the test one, so the main file is read from disk.
    private static Properties mainApplicationProperties() throws IOException {
        Properties properties = new Properties();
        try (InputStream stream = Files.newInputStream(Path.of(MAIN_APPLICATION_PROPERTIES))) {
            properties.load(stream);
        }
        return properties;
    }

    private static List<Class<?>> generatedClients(String apiPackage, String expectedClient)
            throws IOException, URISyntaxException, ClassNotFoundException {
        URL packageUrl = OnboardingFunctionsClientTenantPropagationConfigTest.class.getClassLoader()
                .getResource(apiPackage.replace('.', '/'));
        assertNotNull(packageUrl, "Generated clients are missing from the classpath: " + apiPackage);
        assertEquals("file", packageUrl.getProtocol());

        List<String> classNames;
        try (Stream<Path> files = Files.list(Path.of(packageUrl.toURI()))) {
            classNames = files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith("Api.class"))
                    .map(name -> apiPackage + "." + name.substring(0, name.length() - ".class".length()))
                    .sorted()
                    .toList();
        }
        assertTrue(classNames.contains(apiPackage + "." + expectedClient));

        List<Class<?>> clients = new ArrayList<>();
        for (String className : classNames) {
            clients.add(Class.forName(className));
        }
        return clients;
    }
}