package it.pagopa.selfcare.product.entity;

import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import org.apache.commons.lang3.StringUtils;

import java.time.Instant;
import java.util.*;

public class Product {

    public static final String CONTRACT_TYPE_DEFAULT = "DEFAULT";

    private String id;
    private String alias;
    private String logo;
    private String depictImageUrl;
    private String title;
    private String logoBgColor;
    private String description;
    private String urlPublic;
    private String urlBO;
    private Instant createdAt;
    private String createdBy;
    private Instant modifiedAt;
    private String modifiedBy;
    private Map<PartyRole, ProductRoleInfo> roleMappings;
    private Map<String, Map<PartyRole, ProductRoleInfo>> roleMappingsByInstitutionType;
    private Map<PartyRole, ProductRoleInfo> partnerTechRoleMappings;
    private Map<String, Map<PartyRole, ProductRoleInfo>> partnerTechRoleMappingsByInstitutionType;
    private String roleManagementURL;
    private boolean enabled = false;
    private boolean delegable;
    private boolean invoiceable;
    private boolean requiresParentOnboarding;
    private ProductStatus status;
    private String parentId;
    private List<String> testEnvProductIds;
    private List<String> institutionTypesAllowed;
    private List<List<InstitutionType>> compatibleInstitutionTypes;
    private List<DelegationRule> delegationRules;
    private String identityTokenAudience;
    private Map<String, BackOfficeConfigurations> backOfficeEnvironmentConfigurations;
    private Product parent;
    private List<String> consumers;
    private Map<String, ContractTemplate> institutionContractMappings;
    private Map<String, ContractTemplate> institutionAggregatorContractMappings;
    private Map<String, ContractTemplate> userContractMappings;
    private Map<String, ContractTemplate> userAggregatorContractMappings;
    private Map<String, Map<String, List<EmailTemplate>>> emailTemplates;
    private List<String> allowedInstitutionTaxCode;
    private Integer expirationDate;
    private List<OriginEntry> institutionOrigins;
    private boolean allowIndividualOnboarding;
    private boolean allowCompanyOnboarding;
    private boolean contractEnabled;

    /**
     * Configuration of the multistep signing flow.
     * If null, the product follows the standard flow (single signature → COMPLETED).
     */
    private SigningConfiguration signingConfiguration;

    /**
     * List of institutions that manage this product.
     * Each institution is associated with a signing step.
     * If null or empty, the product has no managing institutions (standard flow).
     */
    private List<ManagingInstitution> managingInstitutions;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getLogo() {
        return logo;
    }

    public void setLogo(String logo) {
        this.logo = logo;
    }

    public String getDepictImageUrl() {
        return depictImageUrl;
    }

    public void setDepictImageUrl(String depictImageUrl) {
        this.depictImageUrl = depictImageUrl;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getLogoBgColor() {
        return logoBgColor;
    }

    public void setLogoBgColor(String logoBgColor) {
        this.logoBgColor = logoBgColor;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getUrlPublic() {
        return urlPublic;
    }

    public void setUrlPublic(String urlPublic) {
        this.urlPublic = urlPublic;
    }

    public String getUrlBO() {
        return urlBO;
    }

    public void setUrlBO(String urlBO) {
        this.urlBO = urlBO;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public Instant getModifiedAt() {
        return modifiedAt;
    }

    public void setModifiedAt(Instant modifiedAt) {
        this.modifiedAt = modifiedAt;
    }

    public String getModifiedBy() {
        return modifiedBy;
    }

    public void setModifiedBy(String modifiedBy) {
        this.modifiedBy = modifiedBy;
    }

    /**
     * This method returns roleMappings associate with a specific InstitutionType on
     * roleMappingsByInstitutionType map. In case none InstitutionType exists on
     * roleMappingsByInstitutionType, it returns roleMappings.
     *
     * @param institutionType InstitutionType
     * @return Map<PartyRole, ProductRoleInfo>
     */
    public Map<PartyRole, ProductRoleInfo> getRoleMappings(String institutionType) {
        if (Objects.nonNull(institutionType)
                && Objects.nonNull(roleMappingsByInstitutionType)
                && roleMappingsByInstitutionType.containsKey(institutionType)) {
            return roleMappingsByInstitutionType.get(institutionType);
        }
        return roleMappings;
    }

  public Map<String, Map<PartyRole, ProductRoleInfo>> getRoleMappingsByInstitutionType() {
    return roleMappingsByInstitutionType;
  }

  public Map<PartyRole, List<ProductRoleInfo>> getAllRoleMappings() {
        Map<PartyRole, List<ProductRoleInfo>> roleInfoMap = new HashMap<>();
        Optional.ofNullable(roleMappings)
                .ifPresent(
                        roleMappings ->
                                roleMappings.forEach(
                                        (key, value) -> {
                                            List<ProductRoleInfo> productRoles = new ArrayList<>();
                                            productRoles.add(value);
                                            roleInfoMap.put(key, productRoles);
                                        }));
        Optional.ofNullable(roleMappingsByInstitutionType)
                .map(Map::values)
                .ifPresent(
                        items ->
                                items.stream()
                                        .map(Map::entrySet)
                                        .forEach(
                                                item ->
                                                        item.forEach(
                                                                entry -> {
                                                                    List<ProductRoleInfo> productRoles =
                                                                            roleInfoMap.getOrDefault(entry.getKey(), new ArrayList<>());
                                                                    productRoles.add(entry.getValue());
                                                                    roleInfoMap.put(entry.getKey(), productRoles);
                                                                })));
        return roleInfoMap;
    }

    public void setRoleMappings(Map<PartyRole, ProductRoleInfo> roleMappings) {
        this.roleMappings = roleMappings;
    }

    public void setRoleMappingsByInstitutionType(
            Map<String, Map<PartyRole, ProductRoleInfo>> roleMappingsByInstitutionType) {
        this.roleMappingsByInstitutionType = roleMappingsByInstitutionType;
    }

  public Map<String, Map<PartyRole, ProductRoleInfo>> getPartnerTechRoleMappingsByInstitutionType() {
    return partnerTechRoleMappingsByInstitutionType;
  }

  public Map<PartyRole, ProductRoleInfo> getPartnerTechRoleMappings(String institutionType) {
    if (Objects.nonNull(institutionType)
      && Objects.nonNull(partnerTechRoleMappingsByInstitutionType)
      && partnerTechRoleMappingsByInstitutionType.containsKey(institutionType)) {
      return partnerTechRoleMappingsByInstitutionType.get(institutionType);
    }
    return partnerTechRoleMappings;
  }

  public Map<PartyRole, List<ProductRoleInfo>> getAllPartnerTechRoleMappings() {
    Map<PartyRole, List<ProductRoleInfo>> roleInfoMap = new HashMap<>();
    Optional.ofNullable(partnerTechRoleMappings)
      .ifPresent(
        roleMappings ->
          roleMappings.forEach(
            (key, value) -> {
              List<ProductRoleInfo> productRoles = new ArrayList<>();
              productRoles.add(value);
              roleInfoMap.put(key, productRoles);
            }));
    Optional.ofNullable(partnerTechRoleMappingsByInstitutionType)
      .map(Map::values)
      .ifPresent(
        items ->
          items.stream()
            .map(Map::entrySet)
            .forEach(
              item ->
                item.forEach(
                  entry -> {
                    List<ProductRoleInfo> productRoles =
                      roleInfoMap.getOrDefault(entry.getKey(), new ArrayList<>());
                    productRoles.add(entry.getValue());
                    roleInfoMap.put(entry.getKey(), productRoles);
                  })));
    return roleInfoMap;
  }

  public void setPartnerTechRoleMappings(Map<PartyRole, ProductRoleInfo> parnerTechRoleMappings) {
    this.partnerTechRoleMappings = parnerTechRoleMappings;
  }

  public void setPartnerTechRoleMappingsByInstitutionType(
    Map<String, Map<PartyRole, ProductRoleInfo>> partnerTechRoleMappingsByInstitutionType) {
    this.partnerTechRoleMappingsByInstitutionType = partnerTechRoleMappingsByInstitutionType;
  }

    public String getRoleManagementURL() {
        return roleManagementURL;
    }

    public void setRoleManagementURL(String roleManagementURL) {
        this.roleManagementURL = roleManagementURL;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isDelegable() {
        return delegable;
    }

    public void setDelegable(boolean delegable) {
        this.delegable = delegable;
    }

    public boolean isInvoiceable() {
        return invoiceable;
    }

    public void setInvoiceable(boolean invoiceable) {
        this.invoiceable = invoiceable;
    }

    public boolean isRequiresParentOnboarding() {
        return requiresParentOnboarding;
    }

    public void setRequiresParentOnboarding(boolean requiresParentOnboarding) {
        this.requiresParentOnboarding = requiresParentOnboarding;
    }

    public ProductStatus getStatus() {
        return status;
    }

    public void setStatus(ProductStatus status) {
        this.status = status;
    }

    public String getParentId() {
        return parentId;
    }

    public void setParentId(String parentId) {
        this.parentId = parentId;
    }

    public String getIdentityTokenAudience() {
        return identityTokenAudience;
    }

    public void setIdentityTokenAudience(String identityTokenAudience) {
        this.identityTokenAudience = identityTokenAudience;
    }

    public Map<String, BackOfficeConfigurations> getBackOfficeEnvironmentConfigurations() {
        return backOfficeEnvironmentConfigurations;
    }

    public void setBackOfficeEnvironmentConfigurations(
            Map<String, BackOfficeConfigurations> backOfficeEnvironmentConfigurations) {
        this.backOfficeEnvironmentConfigurations = backOfficeEnvironmentConfigurations;
    }

    public Product getParent() {
        return parent;
    }

    public void setParent(Product parent) {
        this.parent = parent;
    }

    public List<String> getTestEnvProductIds() {
        return testEnvProductIds;
    }

    public void setTestEnvProductIds(List<String> testEnvProductIds) {
        this.testEnvProductIds = testEnvProductIds;
    }

    public List<String> getInstitutionTypesAllowed() {
        return institutionTypesAllowed;
    }

    public void setInstitutionTypesAllowed(List<String> institutionTypesAllowed) {
        this.institutionTypesAllowed = institutionTypesAllowed;
    }

    public List<List<InstitutionType>> getCompatibleInstitutionTypes() {
        return compatibleInstitutionTypes;
    }

    public void setCompatibleInstitutionTypes(
            List<List<InstitutionType>> compatibleInstitutionTypes) {
        this.compatibleInstitutionTypes = compatibleInstitutionTypes;
    }

    public List<DelegationRule> getDelegationRules() {
        return delegationRules;
    }

    public void setDelegationRules(List<DelegationRule> delegationRules) {
        this.delegationRules = delegationRules;
    }

    /**
     * Returns the rule for the delegation type (e.g. {@code "PT"}), matched ignoring case and
     * surrounding spaces, or empty when the product puts no constraint on that delegation type
     * (also when the type is unknown or null).
     */
    public Optional<DelegationRule> findDelegationRule(String delegationType) {
        if (Objects.isNull(delegationType)) {
            return Optional.empty();
        }
        String type = delegationType.trim();
        return Optional.ofNullable(delegationRules).orElse(List.of()).stream()
                .filter(rule -> Objects.nonNull(rule) && Objects.nonNull(rule.getDelegationType())
                        && rule.getDelegationType().trim().equalsIgnoreCase(type))
                .findFirst();
    }

    public List<String> getConsumers() {
        return consumers;
    }

    public void setConsumers(List<String> consumers) {
        this.consumers = consumers;
    }

    public boolean canAddAdmin() {
        ContractTemplate userContractTemplate = getUserContractTemplate(CONTRACT_TYPE_DEFAULT);
        return StringUtils.isNotEmpty(userContractTemplate.getContractTemplatePath())
                && StringUtils.isNotEmpty(userContractTemplate.getContractTemplateVersion());
    }

    public Map<String, ContractTemplate> getInstitutionContractMappings() {
        return institutionContractMappings;
    }

    public void setInstitutionContractMappings(
            Map<String, ContractTemplate> institutionContractMappings) {
        this.institutionContractMappings = institutionContractMappings;
    }

    public Map<String, ContractTemplate> getInstitutionAggregatorContractMappings() {
        return institutionAggregatorContractMappings;
    }

    public void setInstitutionAggregatorContractMappings(
            Map<String, ContractTemplate> institutionAggregatorContractMappings) {
        this.institutionAggregatorContractMappings = institutionAggregatorContractMappings;
    }

    public Map<String, ContractTemplate> getUserContractMappings() {
        return userContractMappings;
    }

    public void setUserContractMappings(Map<String, ContractTemplate> userContractMappings) {
        this.userContractMappings = userContractMappings;
    }

    public Map<String, ContractTemplate> getUserAggregatorContractMappings() {
        return userAggregatorContractMappings;
    }

    public void setUserAggregatorContractMappings(Map<String, ContractTemplate> userAggregatorContractMappings) {
        this.userAggregatorContractMappings = userAggregatorContractMappings;
    }

    public String getAlias() {
        return alias;
    }

    public void setAlias(String alias) {
        this.alias = alias;
    }

    public Map<PartyRole, ProductRoleInfo> getRoleMappings() {
        return roleMappings;
    }

    public Map<PartyRole, ProductRoleInfo> getPartnerTechRoleMappings() {
      return partnerTechRoleMappings;
    }

    public Map<String, Map<String, List<EmailTemplate>>> getEmailTemplates() {
        return emailTemplates;
    }

    public void setEmailTemplates(Map<String, Map<String, List<EmailTemplate>>> emailTemplates) {
        this.emailTemplates = emailTemplates;
    }

    /**
     * This method returns contractStorage associate with a specific InstitutionType. In case none
     * InstitutionType exists on contractMapping, it returns a valid ContractTemplate.
     *
     * @param institutionType InstitutionType
     * @return ContractTemplate
     */
    public ContractTemplate getUserContractTemplate(String institutionType) {
        ContractTemplate userContractTemplate = new ContractTemplate();
        if (Objects.nonNull(getUserContractMappings())) {
            if (Objects.nonNull(institutionType)
                    && getUserContractMappings().containsKey(institutionType)) {
                userContractTemplate = getUserContractMappings().get(institutionType);
            } else if (getUserContractMappings().containsKey(CONTRACT_TYPE_DEFAULT)) {
                userContractTemplate = getUserContractMappings().get(CONTRACT_TYPE_DEFAULT);
            }
        }
        return userContractTemplate;
    }

    /**
     * This method returns contractStorage associate with a specific InstitutionType. In case none
     * InstitutionType exists on contractMapping, it returns a valid ContractTemplate.
     *
     * @param institutionType InstitutionType
     * @return ContractTemplate
     */
    public ContractTemplate getInstitutionContractTemplate(String institutionType) {
        ContractTemplate contractTemplate = new ContractTemplate();
        if (Objects.nonNull(getInstitutionContractMappings())) {
            if (Objects.nonNull(institutionType)
                    && getInstitutionContractMappings().containsKey(institutionType)) {
                contractTemplate = getInstitutionContractMappings().get(institutionType);
            } else if (getInstitutionContractMappings().containsKey(CONTRACT_TYPE_DEFAULT)) {
                contractTemplate = getInstitutionContractMappings().get(CONTRACT_TYPE_DEFAULT);
            }
        }
        return contractTemplate;
    }

    /**
     * This method returns ContractTemplate associate with a specific InstitutionType for UserAggregatorContract.
     * In case none InstitutionType exists on contractMapping, it returns the default ContractTemplate.
     *
     * @param institutionType InstitutionType
     * @return ContractTemplate
     */
    public ContractTemplate getUserAggregatorContractTemplate(String institutionType) {
        ContractTemplate userAggregatorContractTemplate = new ContractTemplate();
        if (Objects.nonNull(getUserAggregatorContractMappings())) {
            if (Objects.nonNull(institutionType)
                    && getUserAggregatorContractMappings().containsKey(institutionType)) {
                userAggregatorContractTemplate = getUserAggregatorContractMappings().get(institutionType);
            } else if (getUserAggregatorContractMappings().containsKey(CONTRACT_TYPE_DEFAULT)) {
                userAggregatorContractTemplate = getUserAggregatorContractMappings().get(CONTRACT_TYPE_DEFAULT);
            }
        }
        return userAggregatorContractTemplate;
    }

    public ContractTemplate getInstitutionAggregatorContractTemplate(String institutionType) {
        ContractTemplate contractTemplate = new ContractTemplate();
        if (Objects.nonNull(getInstitutionAggregatorContractMappings())) {
            if (Objects.nonNull(institutionType)
                    && getInstitutionAggregatorContractMappings().containsKey(institutionType)) {
                contractTemplate = getInstitutionAggregatorContractMappings().get(institutionType);
            } else if (getInstitutionAggregatorContractMappings().containsKey(CONTRACT_TYPE_DEFAULT)) {
                contractTemplate = getInstitutionAggregatorContractMappings().get(CONTRACT_TYPE_DEFAULT);
            }
        }
        return contractTemplate;
    }

    /**
     * This method returns EmailTemplate associate with a specific InstitutionType and workflowType for emailTemplates.
     * In case none InstitutionType and none workflowType exist on mapping, it returns empty object.
     *
     * @param institutionType InstitutionType
     * @param workflowType workflowType
     * @param status status
     * @return EmailTemplate
     */
    public Optional<EmailTemplate> getEmailTemplate(String institutionType, String workflowType, String status) {
        if (getEmailTemplates() == null || institutionType == null || workflowType == null) {
            return Optional.empty();
        }

        Map<String, Map<String, List<EmailTemplate>>> templates = getEmailTemplates();

        Map<String, List<EmailTemplate>> workflowMap = templates.get(institutionType);
        if (workflowMap != null && workflowMap.containsKey(workflowType)) {
            return workflowMap.get(workflowType)
                    .stream()
                    .filter(emailTemplate -> emailTemplate.getStatus().name().equals(status))
                    .findFirst();
        }

        // Fallback on CONTRACT_TYPE_DEFAULT
        Map<String, List<EmailTemplate>> defaultWorkflowMap = templates.get(CONTRACT_TYPE_DEFAULT);
        if (defaultWorkflowMap != null && defaultWorkflowMap.containsKey(workflowType)) {
            return defaultWorkflowMap.get(workflowType)
                    .stream()
                    .filter(emailTemplate -> emailTemplate.getStatus().name().equals(status))
                    .findFirst();
        }

        return Optional.empty();
    }

    public List<String> getAllowedInstitutionTaxCode() {
        return allowedInstitutionTaxCode;
    }

    public void setAllowedInstitutionTaxCode(List<String> allowedInstitutionTaxCode) {
        this.allowedInstitutionTaxCode = allowedInstitutionTaxCode;
    }

    public Integer getExpirationDate() {
        return expirationDate;
    }

    public void setExpirationDate(Integer expirationDate) {
        this.expirationDate = expirationDate;
    }

    public boolean isAllowIndividualOnboarding() {
        return allowIndividualOnboarding;
    }

    public void setAllowIndividualOnboarding(boolean allowIndividualOnboarding) {
        this.allowIndividualOnboarding = allowIndividualOnboarding;
    }

    public boolean isAllowCompanyOnboarding() {
        return allowCompanyOnboarding;
    }

    public void setAllowCompanyOnboarding(boolean allowCompanyOnboarding) {
        this.allowCompanyOnboarding = allowCompanyOnboarding;
    }

    public boolean isContractEnabled() {
        return contractEnabled;
    }

    public void setContractEnabled(boolean contractEnabled) {
        this.contractEnabled = contractEnabled;
    }

    public List<OriginEntry> getInstitutionOrigins() {
        return institutionOrigins;
    }

    public void setInstitutionOrigins(List<OriginEntry> institutionOrigins) {
        this.institutionOrigins = institutionOrigins;
    }

    public SigningConfiguration getSigningConfiguration() {
        return signingConfiguration;
    }

    public void setSigningConfiguration(SigningConfiguration signingConfiguration) {
        this.signingConfiguration = signingConfiguration;
    }

    public List<ManagingInstitution> getManagingInstitutions() {
        return managingInstitutions;
    }

    public void setManagingInstitutions(List<ManagingInstitution> managingInstitutions) {
        this.managingInstitutions = managingInstitutions;
    }
}
