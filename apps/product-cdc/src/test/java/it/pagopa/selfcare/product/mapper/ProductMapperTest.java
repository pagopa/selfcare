package it.pagopa.selfcare.product.mapper;

import static org.junit.jupiter.api.Assertions.*;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.product.conf.JacksonConfiguration;
import it.pagopa.selfcare.product.entity.BackOfficeConfigurations;
import it.pagopa.selfcare.product.model.BackOfficeEnvironmentConfiguration;
import it.pagopa.selfcare.product.model.BackOfficeRole;
import it.pagopa.selfcare.product.model.ContractTemplate;
import it.pagopa.selfcare.product.model.ContractType;
import it.pagopa.selfcare.product.model.DelegationRule;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.RoleMapping;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import it.pagopa.selfcare.product.model.enums.OnboardingType;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ProductMapperTest {

  @Inject ProductMapper mapper;

  private static JacksonConfiguration jacksonConfiguration;

  @BeforeAll
  static void setup() {
    jacksonConfiguration = new JacksonConfiguration();
  }

  @Test
  void mapBackOfficeConfigs_shouldMapEntriesByEnvironment() {
    BackOfficeEnvironmentConfiguration config = new BackOfficeEnvironmentConfiguration();
    config.setEnv("PROD");

    Map<String, BackOfficeConfigurations> result = mapper.mapBackOfficeConfigs(List.of(config));

    assertNotNull(result);
    assertEquals(0, result.size());
  }

  @Test
  void mapContracts_shouldConvertModel() throws IOException {
    // given
    try (InputStream inputStream =
        getClass().getClassLoader().getResourceAsStream("product.json")) {
      assertNotNull(inputStream, "File product.json not found  in src/test/resources");

      it.pagopa.selfcare.product.model.Product product =
          jacksonConfiguration
              .objectMapper()
              .readValue(inputStream, it.pagopa.selfcare.product.model.Product.class);

      assertNotNull(product);

      // when
      it.pagopa.selfcare.product.entity.Product productEntity = mapper.toResource(product);

      // then
      assertNotNull(productEntity);
      assertEquals(product.getProductId(), productEntity.getId());
      assertEquals(product.getParentId(), productEntity.getParentId());
      assertEquals("https://baseurl.it/", productEntity.getUrlPublic());
      assertEquals(
          "https://baseurl.it/idp/selfcare/resolve-identity?id=<IdentityToken>",
          productEntity.getUrlBO());
      assertNotNull(productEntity.getBackOfficeEnvironmentConfigurations());
      assertFalse(productEntity.getBackOfficeEnvironmentConfigurations().containsKey("PROD"));
      assertTrue(productEntity.getBackOfficeEnvironmentConfigurations().containsKey("Locale"));
      assertEquals(
          product.getInstitutionTypesAllowed(), productEntity.getInstitutionTypesAllowed());
      assertEquals(
          product.getFeatures().isRequiresParentOnboarding(),
          productEntity.isRequiresParentOnboarding());
      assertTrue(productEntity.isContractEnabled());
      assertEquals(product.getDescription(), productEntity.getDescription());
      assertEquals("identity.it", productEntity.getIdentityTokenAudience());
      String jsonEntity =
          jacksonConfiguration
              .objectMapper()
              .writerWithDefaultPrettyPrinter()
              .writeValueAsString(productEntity);
      System.out.println("Mapped Product Entity:");
      System.out.println(jsonEntity);
    }
  }

  @Test
  void toResource_shouldMapTspContractsAttachmentsAndRoles() {
    Product product =
        Product.builder()
            .contracts(
                List.of(
                    contract(ContractType.CONTRACT, "contract-path"),
                    contract(ContractType.ATTACHMENT, "attachment-path")))
            .roleMappings(
                List.of(
                    RoleMapping.builder()
                        .role("MANAGER")
                        .institutionType(InstitutionType.TSP)
                        .backOfficeRoles(List.of(new BackOfficeRole()))
                        .build()))
            .build();

    var result = mapper.toResource(product);

    var contract = result.getInstitutionContractMappings().get("TSP");
    assertEquals("contract-path", contract.getContractTemplatePath());
    assertEquals(1, contract.getAttachments().size());
    assertEquals("attachment-path", contract.getAttachments().get(0).getTemplatePath());
    assertTrue(result.getRoleMappingsByInstitutionType().get("TSP").containsKey(PartyRole.MANAGER));
  }

  @Test
  void mapCompatibleInstitutionTypes_shouldMapMatrixAndSerializeIt() throws IOException {
    Product product =
        Product.builder()
            .compatibleInstitutionTypes(
                List.of(
                    List.of(InstitutionType.PA, InstitutionType.TSP),
                    List.of(InstitutionType.GSP)))
            .build();

    var result = mapper.toResource(product);

    assertEquals(
        List.of(
            List.of(
                it.pagopa.selfcare.onboarding.common.InstitutionType.PA,
                it.pagopa.selfcare.onboarding.common.InstitutionType.TSP),
            List.of(it.pagopa.selfcare.onboarding.common.InstitutionType.GSP)),
        result.getCompatibleInstitutionTypes());
    assertTrue(
        jacksonConfiguration
            .objectMapper()
            .writeValueAsString(result)
            .contains("\"compatibleInstitutionTypes\":[[\"PA\",\"TSP\"],[\"GSP\"]]"));
  }

  @Test
  void mapCompatibleInstitutionTypes_shouldMapAbsentAndEmptyMatricesToEmptyList()
      throws IOException {
    var absent = mapper.toResource(Product.builder().build());
    var empty = mapper.toResource(Product.builder().compatibleInstitutionTypes(List.of()).build());

    assertTrue(absent.getCompatibleInstitutionTypes().isEmpty());
    assertTrue(empty.getCompatibleInstitutionTypes().isEmpty());
    assertTrue(
        jacksonConfiguration
            .objectMapper()
            .writeValueAsString(absent)
            .contains("\"compatibleInstitutionTypes\":[]"));
  }

  @Test
  void mapDelegationRules_shouldMapRulesAndSerializeThem() throws IOException {
    Product product =
        Product.builder()
            .delegationRules(
                Arrays.asList(
                    DelegationRule.builder()
                        .delegationType(" PT ")
                        .fromInstitutionTypes(
                            List.of(InstitutionType.PA, InstitutionType.DEFAULT))
                        .toInstitutionTypes(List.of(InstitutionType.PT))
                        .build(),
                    DelegationRule.builder()
                        .delegationType("MEMBERSHIP")
                        .fromInstitutionTypes(List.of(InstitutionType.PSP))
                        .build(),
                    DelegationRule.builder()
                        .fromInstitutionTypes(List.of(InstitutionType.PA))
                        .build(),
                    DelegationRule.builder()
                        .delegationType("  ")
                        .fromInstitutionTypes(List.of(InstitutionType.PA))
                        .build(),
                    null))
            .build();

    var result = mapper.toResource(product);

    assertEquals(2, result.getDelegationRules().size());
    var pt = result.getDelegationRules().get(0);
    assertEquals("PT", pt.getDelegationType());
    assertEquals(
        List.of(it.pagopa.selfcare.onboarding.common.InstitutionType.PA),
        pt.getFromInstitutionTypes());
    assertEquals(
        List.of(it.pagopa.selfcare.onboarding.common.InstitutionType.PT),
        pt.getToInstitutionTypes());
    assertTrue(result.getDelegationRules().get(1).getToInstitutionTypes().isEmpty());
    assertTrue(
        jacksonConfiguration
            .objectMapper()
            .writeValueAsString(result)
            .contains(
                "\"delegationRules\":[{\"delegationType\":\"PT\",\"fromInstitutionTypes\":[\"PA\"],"
                    + "\"toInstitutionTypes\":[\"PT\"]}"));
    assertTrue(mapper.toResource(Product.builder().build()).getDelegationRules().isEmpty());
  }

  @Test
  void mapInstitutionType_shouldMapEverySupportedTypeAndKeepDefaultNull() {
    for (InstitutionType type : InstitutionType.values()) {
      var mapped = mapper.mapInstitutionType(type);
      if (type == InstitutionType.DEFAULT) {
        assertNull(mapped);
      } else {
        assertEquals(type.name(), mapped.name());
      }
    }
  }

  private static ContractTemplate contract(ContractType contractType, String path) {
    return ContractTemplate.builder()
        .onboardingType(OnboardingType.INSTITUTION)
        .institutionType(InstitutionType.TSP)
        .contractType(contractType)
        .path(path)
        .workflowState("REQUEST")
        .build();
  }}
