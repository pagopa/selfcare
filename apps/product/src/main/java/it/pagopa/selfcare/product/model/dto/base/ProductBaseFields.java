package it.pagopa.selfcare.product.model.dto.base;

import it.pagopa.selfcare.product.model.*;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import it.pagopa.selfcare.product.model.enums.ProductStatus;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Data
@SuperBuilder
@NoArgsConstructor
public class ProductBaseFields {

  @NotBlank private String productId;
  @NotBlank private String tenantId;

  private String parentId;
  private String alias;
  private String title;
  private String description;

  private ProductStatus status;
  private List<String> consumers;

  private VisualConfiguration visualConfiguration;
  private Features features;

  private List<RoleMapping> roleMappings;
  private List<RoleMapping> partnerTechRoleMappings;
  private List<ContractTemplateConfig> contracts;
  private List<OriginEntry> institutionOrigins;
  private List<EmailTemplateConfig> emailTemplates;
  private List<BackOfficeEnvironmentConfiguration> backOfficeEnvironmentConfigurations;
  private List<String> testEnvProductIds;
  private List<String> institutionTypesAllowed;
  private List<List<InstitutionType>> compatibleInstitutionTypes;
  private List<DelegationRule> delegationRules;
  private SigningConfiguration signingConfiguration;
  private List<ManagingInstitution> managingInstitutions;
  private List<WorkflowRule> workflowRules;
  private List<RequiredDocument> requiredDocuments;
}
