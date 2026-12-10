package it.pagopa.selfcare.dashboard.config.restclient;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import feign.RequestTemplate;
import it.pagopa.selfcare.commons.connector.rest.interceptor.AuthorizationHeaderInterceptor;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.commons.tenant.UnresolvedTenantException;
import it.pagopa.selfcare.dashboard.client.DocumentContentRestClient;
import it.pagopa.selfcare.dashboard.client.DocumentRestClient;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.cloud.openfeign.support.SpringMvcContract;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Import;

class DocumentRestClientConfigTest {

    private final TenantContext tenantContext = new TenantContext();

    @AfterEach
    void tearDown() {
        tenantContext.clear();
    }

    @Test
    void documentFeignClientsUseDocumentRestClientConfig() {
        assertArrayEquals(
                new Class<?>[] {DocumentRestClientConfig.class},
                DocumentRestClient.class.getAnnotation(FeignClient.class).configuration());
        assertArrayEquals(
                new Class<?>[] {DocumentRestClientConfig.class},
                DocumentContentRestClient.class.getAnnotation(FeignClient.class).configuration());
    }

    @Test
    void documentRestClientConfigImportsAuthorizationHeaderInterceptor() {
        Import importAnnotation = DocumentRestClientConfig.class.getAnnotation(Import.class);

        assertTrue(Arrays.asList(importAnnotation.value()).contains(AuthorizationHeaderInterceptor.class));
    }

    @Test
    void documentRestClientConfigForwardsTheValidatedTenant() {
        tenantContext.setTenantId("pnpg");

        try (AnnotationConfigApplicationContext context = documentClientContext()) {
            RequestTemplate template = new RequestTemplate();
            template.header("X-Tenant-Id", "AR");
            context.getBean(AuthorizationHeaderInterceptor.class).apply(template);

            Collection<String> tenantHeaders = template.headers().get("X-Tenant-Id");
            assertEquals(1, tenantHeaders.size());
            assertEquals("PNPG", tenantHeaders.iterator().next());
        }
    }

    @Test
    void documentRestClientConfigRejectsCallsWithoutTenant() {
        try (AnnotationConfigApplicationContext context = documentClientContext()) {
            AuthorizationHeaderInterceptor interceptor = context.getBean(AuthorizationHeaderInterceptor.class);
            RequestTemplate template = new RequestTemplate();

            assertThrows(UnresolvedTenantException.class, () -> interceptor.apply(template));
        }
    }

    @Test
    void signedContractDownloadAcceptsBinaryContent() {
        // OpenFeign uses only the first generated "produces" media type for Accept.
        var contract = new SpringMvcContract().parseAndValidateMetadata(DocumentContentRestClient.class).stream()
                .filter(method -> method.method().getName().equals("_getContractSigned"))
                .findFirst()
                .orElseThrow();

        assertEquals(List.of("application/octet-stream"), contract.template().headers().get("Accept"));
    }

    private AnnotationConfigApplicationContext documentClientContext() {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(ObjectMapper.class);
        context.registerBean(TenantContext.class, () -> tenantContext);
        context.register(DocumentRestClientConfig.class);
        context.refresh();
        return context;
    }
}
