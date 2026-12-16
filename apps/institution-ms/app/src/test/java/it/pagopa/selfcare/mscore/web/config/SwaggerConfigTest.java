package it.pagopa.selfcare.mscore.web.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.selfcare.mscore.connector.azure_storage.AzureBlobClient;
import it.pagopa.selfcare.mscore.connector.rest.UserRegistryConnectorImpl;
import it.pagopa.selfcare.mscore.core.*;
import it.pagopa.selfcare.mscore.web.util.EncryptedTaxCodeParamResolver;
import it.pagopa.selfcare.product.service.ProductService;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
@TestPropertySource(properties = {
        "USER_REGISTRY_API_KEY_AR=test-registry-key",
        "ONE_MAIL_API_KEY_AR=test-mail-key",
        "SMTP_USR_AR=test-smtp-user",
        "SMTP_PSW_AR=test-smtp-password",
        "INSTITUTION_PRODUCTS_STORAGE_CONNECTION_STRING=DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCD9I1QhZT4gRjAAHEDPazjFIwtg==;BlobEndpoint=http://localhost:10000/devstoreaccount1;",
        "INSTITUTION_MAIL_TEMPLATES_STORAGE_CONNECTION_STRING=DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCD9I1QhZT4gRjAAHEDPazjFIwtg==;BlobEndpoint=http://localhost:10000/devstoreaccount1;"
})
@Slf4j
class SwaggerConfigTest {

    @MockBean
    ExternalService externalService;

    @MockBean
    InstitutionService institutionService;

    @MockBean
    OnboardingService onboardingService;

    @MockBean
    AzureBlobClient azureBlobClient;

    @MockBean
    ProductService productService;

    @Autowired
    WebApplicationContext context;

    @MockBean
    DelegationService delegationService;

    @MockBean
    EventsService eventsService;

    @MockBean
    private EncryptedTaxCodeParamResolver encryptedTaxCodeParamResolver;

    @MockBean
    private UserRegistryConnectorImpl userRegistryConnector;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void swaggerSpringPlugin() throws Exception {
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        mockMvc.perform(MockMvcRequestBuilders.get("/v3/api-docs").accept(MediaType.APPLICATION_JSON))
                .andExpect(MockMvcResultMatchers.status().is2xxSuccessful()).andDo(result -> {
                    assertNotNull(result);
                    assertNotNull(result.getResponse());
                    final String content = result.getResponse().getContentAsString();
                    checkPlaceholders(content);
                    assertFalse(content.isBlank());
                    assertFalse(content.contains("${"), "Generated swagger contains placeholders");
                    Object swagger = objectMapper.readValue(result.getResponse().getContentAsString(), Object.class);
                    checkOperationTagsAreSorted(content);
                    String formatted = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(swagger);
                    Path basePath = Paths.get("src/main/docs/");
                    Files.createDirectories(basePath);
                    Files.write(basePath.resolve("openapi.json"), formatted.getBytes());
                });
    }

    private void checkOperationTagsAreSorted(String content) throws Exception {
        final JsonNode paths = objectMapper.readTree(content).path("paths");
        paths.fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
            final List<String> tags = new ArrayList<>();
            operation.getValue().path("tags").forEach(tag -> tags.add(tag.asText()));
            assertEquals(tags.stream().sorted().toList(), tags,
                    "Tags of " + operation.getKey() + " " + path.getKey() + " are not sorted");
        }));
    }

    private static void checkPlaceholders(String content) {
        Pattern pattern = Pattern.compile("\\$\\{(.*?)\\}");
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            log.error("\033[31m An error occurred with placeholder: {}", matcher.group(1));
        }
    }
}
