package it.pagopa.selfcare.product.mapper;

import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.product.entity.ProductRoleInfo;
import it.pagopa.selfcare.product.entity.ProductStatus;
import it.pagopa.selfcare.product.model.*;
import it.pagopa.selfcare.product.model.enums.OnboardingType;
import java.util.*;
import java.util.stream.Collectors;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mapper(componentModel = "cdi")
public interface ProductMapper {

  String DEFAULT_TYPE = "DEFAULT";

  @Mapping(target = "logo", source = "visualConfiguration.logoUrl")
  @Mapping(target = "logoBgColor", source = "visualConfiguration.logoBgColor")
  @Mapping(target = "depictImageUrl", source = "visualConfiguration.depictImageUrl")
  @Mapping(target = "createdAt", source = "metadata.createdAt")
  @Mapping(target = "createdBy", source = "metadata.createdBy")
  @Mapping(target = "modifiedAt", source = "metadata.createdAt")
  @Mapping(target = "modifiedBy", source = "metadata.createdBy")

  // Flattening delle Features
  @Mapping(target = "id", source = "productId")
  @Mapping(
      target = "urlPublic",
      expression =
          "java(mapBackOfficeConfigsProdurlBOurlPublic(entity.getBackOfficeEnvironmentConfigurations()))")
  @Mapping(target = "allowCompanyOnboarding", source = "features.allowCompanyOnboarding")
  @Mapping(target = "allowIndividualOnboarding", source = "features.allowIndividualOnboarding")
  @Mapping(target = "delegable", source = "features.delegable")
  @Mapping(target = "invoiceable", source = "features.invoiceable")
  @Mapping(
      target = "requiresParentOnboarding",
      source = "features.requiresParentOnboarding")
  @Mapping(target = "contractEnabled", source = "features.contractEnabled")
  @Mapping(target = "parentId", source = "parentId")
  @Mapping(target = "institutionTypesAllowed", source = "institutionTypesAllowed")
  @Mapping(
      target = "compatibleInstitutionTypes",
      source = "compatibleInstitutionTypes",
      qualifiedByName = "mapCompatibleInstitutionTypes")
  @Mapping(
      target = "delegationRules",
      source = "delegationRules",
      qualifiedByName = "mapDelegationRules")
  @Mapping(target = "allowedInstitutionTaxCode", source = "features.allowedInstitutionTaxCode")
  @Mapping(target = "enabled", source = "features.enabled")
  @Mapping(target = "expirationDate", source = "features.expirationDays")
  @Mapping(
      target = "backOfficeEnvironmentConfigurations",
      source = "backOfficeEnvironmentConfigurations",
      qualifiedByName = "mapBackOfficeConfigs")
  @Mapping(target = "roleMappings", source = "roleMappings", qualifiedByName = "mapRoleMappings")
  @Mapping(target = "partnerTechRoleMappings", source = "partnerTechRoleMappings", qualifiedByName = "mapRoleMappings")
  @Mapping(
      target = "roleMappingsByInstitutionType",
      source = "roleMappings",
      qualifiedByName = "mapRoleMappingsByInstitutionType")
  @Mapping(
    target = "partnerTechRoleMappingsByInstitutionType",
    source = "partnerTechRoleMappings",
    qualifiedByName = "mapRoleMappingsByInstitutionType")
  @Mapping(
      target = "institutionContractMappings",
      expression =
          "java(mapContracts(entity.getContracts(), it.pagopa.selfcare.product.model.enums.OnboardingType.INSTITUTION))")
  @Mapping(
      target = "institutionAggregatorContractMappings",
      expression =
          "java(mapContracts(entity.getContracts(), it.pagopa.selfcare.product.model.enums.OnboardingType.INSTITUTION_AGGREGATOR))")
  @Mapping(
      target = "userContractMappings",
      expression =
          "java(mapContracts(entity.getContracts(), it.pagopa.selfcare.product.model.enums.OnboardingType.USER))")
  @Mapping(
      target = "userAggregatorContractMappings",
      expression =
          "java(mapContracts(entity.getContracts(), it.pagopa.selfcare.product.model.enums.OnboardingType.USER_AGGREGATOR))")
  @Mapping(
      target = "emailTemplates",
      expression = "java(mapEmailTemplates(entity.getEmailTemplates()))")
  @Mapping(target = "status", source = "status", qualifiedByName = "mapProductStatus")
  @Mapping(
      target = "urlBO",
      expression =
          "java(mapBackOfficeConfigsProdurlBOurl(entity.getBackOfficeEnvironmentConfigurations()))")
  @Mapping(
      target = "identityTokenAudience",
      expression =
          "java(mapBackOfficeConfigsIdentityTokenAudience(entity.getBackOfficeEnvironmentConfigurations()))")
  it.pagopa.selfcare.product.entity.Product toResource(Product entity);

  @Named("mapProductStatus")
  default ProductStatus mapProductStatus(
      it.pagopa.selfcare.product.model.enums.ProductStatus status) {
    if (status == null) {
      return null;
    }
    return switch (status) {
      case ACTIVE -> ProductStatus.ACTIVE;
      case INACTIVE -> ProductStatus.INACTIVE;
      case TESTING -> ProductStatus.TESTING;
      default -> ProductStatus.PHASE_OUT;
    };
  }

  @Mapping(target = "url", source = "urlBO")
  it.pagopa.selfcare.product.entity.BackOfficeConfigurations toBackOfficeResource(
      BackOfficeEnvironmentConfiguration entity);

  @Mapping(target = "roles", source = "backOfficeRoles", qualifiedByName = "mapRoleResource")
  ProductRoleInfo toRoleResource(RoleMapping entity);

  @Named("mapRoleResource")
  it.pagopa.selfcare.product.entity.ProductRole toRole(BackOfficeRole roles);

  @Mapping(
      target = "institutionType",
      source = "institutionType",
      qualifiedByName = "mapInstitutionType")
  it.pagopa.selfcare.product.entity.OriginEntry toOriginEntryResource(OriginEntry entity);

  @Named("mapInstitutionType")
  default InstitutionType mapInstitutionType(
      it.pagopa.selfcare.product.model.enums.InstitutionType institutionType) {
    return switch (institutionType) {
      case PA -> InstitutionType.PA;
      case GSP -> InstitutionType.GSP;
      case PG -> InstitutionType.PG;
      case SA -> InstitutionType.SA;
      case PT -> InstitutionType.PT;
      case SCP -> InstitutionType.SCP;
      case PSP -> InstitutionType.PSP;
      case AS -> InstitutionType.AS;
      case REC -> InstitutionType.REC;
      case CON -> InstitutionType.CON;
      case PRV -> InstitutionType.PRV;
      case PRV_PF -> InstitutionType.PRV_PF;
      case GPU -> InstitutionType.GPU;
      case SCEC -> InstitutionType.SCEC;
      case TSP -> InstitutionType.TSP;
      case DEFAULT -> null;
    };
  }

  @Named("mapCompatibleInstitutionTypes")
  default List<List<InstitutionType>> mapCompatibleInstitutionTypes(
      List<List<it.pagopa.selfcare.product.model.enums.InstitutionType>> compatibleTypes) {
    if (compatibleTypes == null) {
      return Collections.emptyList();
    }
    return compatibleTypes.stream()
      .map(types -> types.stream().map(this::mapInstitutionType).toList())
      .toList();
  }

  /**
   * Rules without a delegation type cannot be applied and are dropped; the type is published as
   * written, without surrounding spaces. DEFAULT or unknown institution types are dropped from the
   * lists.
   */
  @Named("mapDelegationRules")
  default List<it.pagopa.selfcare.product.entity.DelegationRule> mapDelegationRules(
      List<DelegationRule> rules) {
    if (rules == null) {
      return Collections.emptyList();
    }
    return rules.stream()
        .filter(rule -> rule != null && rule.getDelegationType() != null
            && !rule.getDelegationType().isBlank())
        .map(
            rule ->
                new it.pagopa.selfcare.product.entity.DelegationRule(
                    rule.getDelegationType().trim(),
                    mapInstitutionTypes(rule.getFromInstitutionTypes()),
                    mapInstitutionTypes(rule.getToInstitutionTypes())))
        .toList();
  }

  private List<InstitutionType> mapInstitutionTypes(
      List<it.pagopa.selfcare.product.model.enums.InstitutionType> types) {
    if (types == null) {
      return Collections.emptyList();
    }
    return types.stream()
        .filter(Objects::nonNull)
        .map(this::mapInstitutionType)
        .filter(Objects::nonNull)
        .toList();
  }

  @Named("mapOnboardingStatus")
  default OnboardingStatus mapInstitutionType(String onboardingStatus) {
    return switch (onboardingStatus) {
      case "TOBEVALIDATED" -> OnboardingStatus.TOBEVALIDATED;
      case "PENDING" -> OnboardingStatus.PENDING;
      case "COMPLETED" -> OnboardingStatus.COMPLETED;
      case "FAILED" -> OnboardingStatus.FAILED;
      case "REJECTED" -> OnboardingStatus.REJECTED;
      case "DELETED" -> OnboardingStatus.DELETED;
      default -> OnboardingStatus.REQUEST;
    };
  }

  @Mapping(target = "contractTemplatePath", source = "path")
  @Mapping(target = "contractTemplateVersion", source = "version")
  @Mapping(target = "attachments", expression = "java(new ArrayList<>())")
  it.pagopa.selfcare.product.entity.ContractTemplate toContractResource(ContractTemplate entity);

  @Mapping(target = "templatePath", source = "path")
  @Mapping(target = "templateVersion", source = "version")
  @Mapping(
      target = "workflowState",
      source = "workflowState",
      qualifiedByName = "mapOnboardingStatus")
  it.pagopa.selfcare.product.entity.AttachmentTemplate toAttachmentResource(
      ContractTemplate entity);

  @Named("mapBackOfficeConfigsProdurlBOurl")
  default String mapBackOfficeConfigsProdurlBOurl(List<BackOfficeEnvironmentConfiguration> list) {
    if (list == null) {
      return null;
    }
    return list.stream()
        .filter(config -> config.getEnv().equalsIgnoreCase("prod"))
        .findFirst()
        .map(BackOfficeEnvironmentConfiguration::getUrlBO)
        .orElse(null);
  }

  @Named("mapBackOfficeConfigsProdurlBOurlPublic")
  default String mapBackOfficeConfigsProdurlBOurlPublic(
      List<BackOfficeEnvironmentConfiguration> list) {
    if (list == null) {
      return null;
    }
    return list.stream()
        .filter(config -> config.getEnv().equalsIgnoreCase("prod"))
        .findFirst()
        .map(BackOfficeEnvironmentConfiguration::getUrlPublic)
        .orElse(null);
  }

  @Named("mapBackOfficeConfigsIdentityTokenAudience")
  default String mapBackOfficeConfigsIdentityTokenAudience(
      List<BackOfficeEnvironmentConfiguration> list) {
    if (list == null) {
      return null;
    }
    return list.stream()
        .filter(config -> config.getEnv().equalsIgnoreCase("prod"))
        .findFirst()
        .map(BackOfficeEnvironmentConfiguration::getIdentityTokenAudience)
        .orElse(null);
  }

  @Named("mapBackOfficeConfigs")
  default Map<String, it.pagopa.selfcare.product.entity.BackOfficeConfigurations>
      mapBackOfficeConfigs(List<BackOfficeEnvironmentConfiguration> list) {
    if (list == null) {
      return null;
    }
    return list.stream()
        .filter(config -> !config.getEnv().equalsIgnoreCase("prod"))
        .collect(
            Collectors.toMap(
                BackOfficeEnvironmentConfiguration::getEnv, this::toBackOfficeResource));
  }

  @Named("mapEmailTemplates")
  default Map<String, Map<String, List<it.pagopa.selfcare.product.entity.EmailTemplate>>>
      mapEmailTemplates(List<EmailTemplate> emailTemplates) {
    if (emailTemplates == null) {
      return Collections.emptyMap();
    }

    Map<String, Map<String, List<it.pagopa.selfcare.product.entity.EmailTemplate>>> result =
        new HashMap<>();

    for (EmailTemplate template : emailTemplates) {
      String institutionType =
          template.getInstitutionType() != null
              ? template.getInstitutionType().name()
              : DEFAULT_TYPE;
      String workflowType = template.getType() != null ? template.getType().name() : DEFAULT_TYPE;

      result
          .computeIfAbsent(institutionType, k -> new HashMap<>())
          .computeIfAbsent(workflowType, k -> new ArrayList<>())
          .add(toEmailTemplateResource(template));
    }

    return result;
  }

  it.pagopa.selfcare.product.entity.EmailTemplate toEmailTemplateResource(EmailTemplate template);

  default Map<String, it.pagopa.selfcare.product.entity.ContractTemplate> mapContracts(
      List<ContractTemplate> contracts, OnboardingType type) {
    if (contracts == null) {
      return Collections.emptyMap();
    }

    Map<String, it.pagopa.selfcare.product.entity.ContractTemplate> result = new HashMap<>();

    for (ContractTemplate contract : contracts) {
      // (INSTITUTION or USER)
      if (contract.getOnboardingType() == type
          && contract.getContractType() == ContractType.CONTRACT) {
        //  (es. "PA", "GSP" o "DEFAULT")
        String key =
            (contract.getInstitutionType() != null)
                ? contract.getInstitutionType().name()
                : DEFAULT_TYPE;

        result.put(key, toContractResource(contract));
      }
    }
    for (ContractTemplate contract : contracts) {
      // (INSTITUTION or USER)
      if (contract.getOnboardingType() == type
          && contract.getContractType() == ContractType.ATTACHMENT) {
        //  (es. "PA", "GSP" o "DEFAULT")
        String key =
            (contract.getInstitutionType() != null)
                ? contract.getInstitutionType().name()
                : DEFAULT_TYPE;

        result.get(key).getAttachments().add(toAttachmentResource(contract));
      }
    }
    return result;
  }

  @Named("mapRoleMappings")
  default Map<PartyRole, it.pagopa.selfcare.product.entity.ProductRoleInfo> mapProductRole(
      List<RoleMapping> roleMappings) {
    Logger logger = LoggerFactory.getLogger(ProductMapper.class);
    if (roleMappings == null) {
      logger.debug("mapProductRole: roleMappings is null");
      return null;
    }
    logger.debug("mapProductRole: roleMappings size = {}", roleMappings.size());
    return roleMappings.stream()
      .filter(roleMapping -> {
        boolean isDefault = it.pagopa.selfcare.product.model.enums.InstitutionType.DEFAULT.equals(roleMapping.getInstitutionType());
        logger.debug("mapProductRole: roleMapping = {}, isDefault = {}", roleMapping, isDefault);
        return isDefault;
      })
        .collect(Collectors.toMap(this::getPartyRole, this::toRoleResource));
  }

  @Named("mapRoleMappingsByInstitutionType")
  default Map<String, Map<PartyRole, it.pagopa.selfcare.product.entity.ProductRoleInfo>>
      mapRoleMappingsByInstitutionType(List<RoleMapping> roleMappings) {
    if (roleMappings == null) {
      return null;
    }
    return roleMappings.stream()
        .filter(
            roleMapping ->
                !roleMapping
                    .getInstitutionType()
                    .equals(it.pagopa.selfcare.product.model.enums.InstitutionType.DEFAULT))
        .collect(
            Collectors.groupingBy(
                roleMapping ->
                    getInstitutionTypeName(mapInstitutionType(roleMapping.getInstitutionType())),
                Collectors.toMap(this::getPartyRole, this::toRoleResource)));
  }

  default String getInstitutionTypeName(InstitutionType institutionType) {
    return institutionType.name();
  }

  default PartyRole getPartyRole(RoleMapping role) {
    return switch (role.getRole()) {
      case "MANAGER" -> PartyRole.MANAGER;
      case "DELEGATE" -> PartyRole.DELEGATE;
      case "SUB_DELEGATE" -> PartyRole.SUB_DELEGATE;
      case "ADMIN_EA" -> PartyRole.ADMIN_EA;
      default -> PartyRole.OPERATOR;
    };
  }
}
