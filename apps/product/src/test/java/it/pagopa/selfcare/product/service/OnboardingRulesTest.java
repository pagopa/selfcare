package it.pagopa.selfcare.product.service;

import static it.pagopa.selfcare.product.model.enums.InstitutionType.DEFAULT;
import static it.pagopa.selfcare.product.model.enums.InstitutionType.GSP;
import static it.pagopa.selfcare.product.model.enums.InstitutionType.PA;
import static it.pagopa.selfcare.product.model.enums.InstitutionType.PSP;
import static it.pagopa.selfcare.product.model.enums.InstitutionType.PT;
import static it.pagopa.selfcare.product.model.enums.InstitutionType.SA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.product.config.OnboardingRulesConfig;
import it.pagopa.selfcare.product.config.OnboardingRulesConfig.ValidationMode;
import it.pagopa.selfcare.product.exception.InvalidRequestException;
import it.pagopa.selfcare.product.model.ContractTemplateConfig;
import it.pagopa.selfcare.product.model.DelegationRule;
import it.pagopa.selfcare.product.model.OriginEntry;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.RoleMapping;
import it.pagopa.selfcare.product.model.SigningConfiguration;
import it.pagopa.selfcare.product.model.WorkflowRule;
import it.pagopa.selfcare.product.model.enums.ContractType;
import it.pagopa.selfcare.product.model.enums.DelegationType;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import it.pagopa.selfcare.product.model.enums.Origin;
import it.pagopa.selfcare.product.model.enums.WorkflowType;
import it.pagopa.selfcare.product.util.InstitutionTypeCompatibility;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

@QuarkusTest
class OnboardingRulesTest {

  @Inject OnboardingRules onboardingRules;

  private static OriginEntry entry(InstitutionType type, Origin origin, Boolean selfOnboarding) {
    return OriginEntry.builder()
        .institutionType(type)
        .origin(origin)
        .selfOnboarding(selfOnboarding)
        .build();
  }

  private static WorkflowRule rule(InstitutionType type, Origin origin, WorkflowType workflow) {
    return WorkflowRule.builder().institutionType(type).origin(origin).workflowType(workflow).build();
  }

  private static OnboardingRules strictRules() {
    return rules(ValidationMode.STRICT);
  }

  private static OnboardingRules rules(ValidationMode mode) {
    OnboardingRulesConfig config = mock(OnboardingRulesConfig.class);
    when(config.validationMode()).thenReturn(mode);
    when(config.allowedInstitutionTypes()).thenReturn(Map.of());
    when(config.allowedWorkflowTypes()).thenReturn(Map.of());
    return new OnboardingRules(config);
  }

  @Test
  void isSelfOnboardingAllowed_isFalseOnlyWhenExplicitlyFalse() {
    assertThat(OnboardingRules.isSelfOnboardingAllowed(entry(null, null, null))).isTrue();
    assertThat(OnboardingRules.isSelfOnboardingAllowed(entry(null, null, true))).isTrue();
    assertThat(OnboardingRules.isSelfOnboardingAllowed(entry(null, null, false))).isFalse();
  }

  @Test
  void checkOriginCoherence_acceptsTypeProvidedByOrigin() {
    assertThat(onboardingRules.checkOriginCoherence(InstitutionType.GPU, Origin.SELC)).isEmpty();
  }

  @Test
  void checkOriginCoherence_rejectsTypeNotProvidedByOrigin() {
    assertThat(onboardingRules.checkOriginCoherence(InstitutionType.SA, Origin.IPA))
        .contains(
            "InstitutionType 'SA' is not allowed for origin 'IPA'. Allowed institution types:"
                + " [GSP, PA, SCEC]");
  }

  @Test
  void checkOriginCoherence_acceptsAnyTypeWhenOriginIsNotConfigured() {
    assertThat(strictRules().checkOriginCoherence(InstitutionType.SA, Origin.IPA)).isEmpty();
  }

  @Test
  void findOriginEntry_matchesBothTypeAndOrigin() {
    OriginEntry gpuSelc = entry(InstitutionType.GPU, Origin.SELC, false);
    Product product =
        Product.builder()
            .institutionOrigins(
                List.of(entry(InstitutionType.GPU, Origin.IPA, null), gpuSelc))
            .build();

    assertThat(onboardingRules.findOriginEntry(product, InstitutionType.GPU, Origin.SELC))
        .contains(gpuSelc);
    assertThat(onboardingRules.findOriginEntry(product, InstitutionType.PA, Origin.SELC)).isEmpty();
  }

  @Test
  void findOriginEntry_isEmptyWhenProductHasNoOrigins() {
    assertThat(
            onboardingRules.findOriginEntry(
                Product.builder().build(), InstitutionType.PA, Origin.IPA))
        .isEmpty();
  }

  @Test
  void resolveWorkflowType_appliesPrioritiesInOrder() {
    Product countersigned =
        Product.builder()
            .parentId("prod-parent")
            .signingConfiguration(SigningConfiguration.builder().requiredSignatures(2).build())
            .workflowRules(List.of(rule(InstitutionType.PA, Origin.IPA, WorkflowType.FOR_APPROVE)))
            .build();

    assertThat(
            onboardingRules.resolveWorkflowType(
                countersigned, InstitutionType.PT, Origin.SELC, true))
        .contains(WorkflowType.FOR_APPROVE_PT);
    assertThat(
            onboardingRules.resolveWorkflowType(countersigned, InstitutionType.PA, Origin.IPA, true))
        .contains(WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR);
    assertThat(
            onboardingRules.resolveWorkflowType(
                countersigned, InstitutionType.PA, Origin.IPA, false))
        .contains(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
  }

  @Test
  void resolveWorkflowType_usesParentWhenSingleSignature() {
    Product child =
        Product.builder()
            .parentId("prod-parent")
            .signingConfiguration(SigningConfiguration.builder().requiredSignatures(1).build())
            .build();

    assertThat(onboardingRules.resolveWorkflowType(child, InstitutionType.PA, Origin.IPA, false))
        .contains(WorkflowType.CONTRACT_REGISTRATION);
  }

  @Test
  void resolveWorkflowType_usesMatchingWorkflowRule() {
    Product product =
        Product.builder()
            .parentId(" ")
            .workflowRules(
                List.of(
                    rule(InstitutionType.GSP, Origin.IPA, WorkflowType.FOR_APPROVE),
                    rule(InstitutionType.PA, Origin.SELC, WorkflowType.FOR_APPROVE),
                    rule(InstitutionType.PA, Origin.IPA, null),
                    rule(InstitutionType.PA, Origin.IPA, WorkflowType.CONTRACT_REGISTRATION)))
            .build();

    assertThat(onboardingRules.resolveWorkflowType(product, InstitutionType.PA, Origin.IPA, false))
        .contains(WorkflowType.CONTRACT_REGISTRATION);
  }

  @Test
  void resolveWorkflowType_isEmptyWithoutRules() {
    assertThat(
            onboardingRules.resolveWorkflowType(
                Product.builder().build(), InstitutionType.PA, Origin.IPA, false))
        .isEmpty();
  }

  @Test
  void isWorkflowAllowedForOrigin_checksConfiguredOrigins() {
    Product root = Product.builder().build();

    assertThat(onboardingRules.isWorkflowAllowedForOrigin(root, Origin.SELC, WorkflowType.IMPORT))
        .isTrue();
    assertThat(
            onboardingRules.isWorkflowAllowedForOrigin(
                root, Origin.SELC, WorkflowType.CONTRACT_REGISTRATION))
        .isTrue();
    assertThat(onboardingRules.isWorkflowAllowedForOrigin(root, Origin.SELC, WorkflowType.USERS))
        .isFalse();
    assertThat(
            onboardingRules.isWorkflowAllowedForOrigin(
                root, Origin.IPA, WorkflowType.CONTRACT_REGISTRATION))
        .isTrue();
  }

  @Test
  void isWorkflowAllowedForOrigin_skipsProductsWithParent() {
    Product child = Product.builder().parentId("prod-parent").build();

    assertThat(
            onboardingRules.isWorkflowAllowedForOrigin(
                child, Origin.SELC, WorkflowType.CONTRACT_REGISTRATION))
        .isTrue();
  }

  @Test
  void validate_acceptsCoherentConfiguration() {
    Product product =
        Product.builder()
            .productId("prod-pagopa")
            .institutionOrigins(
                List.of(
                    entry(InstitutionType.PA, Origin.IPA, null),
                    entry(InstitutionType.GPU, Origin.SELC, false)))
            .workflowRules(
                List.of(
                    rule(InstitutionType.PA, Origin.IPA, WorkflowType.CONTRACT_REGISTRATION),
                    rule(InstitutionType.GPU, Origin.SELC, WorkflowType.FOR_APPROVE_GPU)))
            .build();

    assertThat(onboardingRules.validate(product)).isEmpty();
    assertThat(onboardingRules.validate(Product.builder().build())).isEmpty();
  }

  @Test
  void validate_reportsEveryOriginEntryProblem() {
    List<OriginEntry> origins = new ArrayList<>();
    origins.add(entry(null, Origin.IPA, null));
    origins.add(entry(InstitutionType.PA, null, null));
    origins.add(entry(InstitutionType.SA, Origin.IPA, false));
    origins.add(entry(InstitutionType.SA, Origin.IPA, false));
    origins.add(entry(InstitutionType.GSP, Origin.IPA, true));
    origins.add(entry(InstitutionType.GPU, Origin.SELC, null));
    Product product =
        Product.builder()
            .institutionOrigins(origins)
            .workflowRules(
                List.of(rule(InstitutionType.GPU, Origin.SELC, WorkflowType.USERS)))
            .build();

    assertThat(onboardingRules.validate(product))
        .containsExactly(
            "institutionOrigins entry without institutionType or origin",
            "institutionOrigins entry without institutionType or origin",
            "institutionOrigins SA/IPA: InstitutionType 'SA' is not allowed for origin 'IPA'."
                + " Allowed institution types: [GSP, PA, SCEC]",
            "institutionOrigins SA/IPA is duplicated",
            "institutionOrigins SA/IPA: InstitutionType 'SA' is not allowed for origin 'IPA'."
                + " Allowed institution types: [GSP, PA, SCEC]",
            "institutionOrigins GSP/IPA is self-onboardable but has no workflow",
            "institutionOrigins GPU/SELC resolves workflow USERS not allowed for"
                + " origin SELC");
  }

  @Test
  void validate_reportsEveryWorkflowRuleProblem() {
    List<WorkflowRule> rules = new ArrayList<>();
    rules.add(rule(null, Origin.IPA, WorkflowType.FOR_APPROVE));
    rules.add(rule(InstitutionType.PA, null, WorkflowType.FOR_APPROVE));
    rules.add(rule(InstitutionType.PA, Origin.IPA, null));
    rules.add(rule(InstitutionType.PA, Origin.IPA, WorkflowType.CONTRACT_REGISTRATION));
    rules.add(rule(InstitutionType.PA, Origin.IPA, WorkflowType.FOR_APPROVE));
    rules.add(rule(InstitutionType.GSP, Origin.IPA, WorkflowType.FOR_APPROVE));
    Product product =
        Product.builder()
            .institutionOrigins(List.of(entry(InstitutionType.PA, Origin.IPA, null)))
            .workflowRules(rules)
            .build();

    assertThat(onboardingRules.validate(product))
        .containsExactly(
            "workflowRules entry without institutionType, origin or workflowType",
            "workflowRules entry without institutionType, origin or workflowType",
            "workflowRules entry without institutionType, origin or workflowType",
            "workflowRules PA/IPA is duplicated",
            "workflowRules GSP/IPA has no institutionOrigins entry");
  }

  @Test
  void enforce_doesNothingOnCoherentConfiguration() {
    assertThatCode(() -> strictRules().enforce(Product.builder().build()))
        .doesNotThrowAnyException();
  }

  @Test
  void enforce_onlyLogsInWarnMode() {
    Product product =
        Product.builder()
            .productId("prod-test")
            .institutionOrigins(List.of(entry(InstitutionType.PA, Origin.IPA, null)))
            .build();

    assertThatCode(() -> rules(ValidationMode.WARN).enforce(product)).doesNotThrowAnyException();
  }

  @Test
  void enforce_rejectsInStrictMode() {
    Product product =
        Product.builder()
            .productId("prod-test")
            .institutionOrigins(List.of(entry(InstitutionType.PA, Origin.IPA, null)))
            .build();

    assertThatThrownBy(() -> strictRules().enforce(product))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage(
            "Invalid onboarding rules for product prod-test: institutionOrigins PA/IPA is"
                + " self-onboardable but has no workflow");
  }

  private static Product matrixProduct(
      List<List<InstitutionType>> groups, InstitutionType... configured) {
    List<ContractTemplateConfig> contracts = new ArrayList<>();
    List<RoleMapping> roles = new ArrayList<>();
    for (InstitutionType type : configured) {
      contracts.add(
          ContractTemplateConfig.builder()
              .contractType(ContractType.CONTRACT)
              .enabled(true)
              .institutionType(type)
              .build());
      roles.add(RoleMapping.builder().institutionType(type).build());
    }
    return Product.builder()
        .productId("prod-test")
        .compatibleInstitutionTypes(groups)
        .contracts(contracts)
        .roleMappings(roles)
        .build();
  }

  private static List<String> matrixProblems(
      List<List<InstitutionType>> groups, InstitutionType... configured) {
    return strictRules().validate(matrixProduct(groups, configured));
  }

  @Test
  void compatibleInstitutionTypes_absentOrEmptyIsIgnored() {
    assertThat(matrixProblems(null)).isEmpty();
    assertThat(matrixProblems(List.of())).isEmpty();
  }

  @Test
  void compatibleInstitutionTypes_acceptsGroupOfThreeTypes() {
    assertThat(matrixProblems(List.of(List.of(PA, GSP, PSP)), PA, GSP, PSP)).isEmpty();
  }

  @Test
  void compatibleInstitutionTypes_acceptsOverlappingGroups() {
    assertThat(matrixProblems(List.of(List.of(PA, PSP), List.of(PSP, SA)), PA, PSP, SA)).isEmpty();
  }

  @Test
  void compatibleInstitutionTypes_rejectsGroupWithLessThanTwoTypes() {
    assertThat(matrixProblems(List.of(List.of(PA)), PA)).anyMatch(p -> p.contains("at least 2"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsDuplicatedTypesInGroup() {
    assertThat(matrixProblems(List.of(List.of(PA, PA)), PA))
        .anyMatch(p -> p.contains("duplicated types"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsDefaultType() {
    assertThat(matrixProblems(List.of(List.of(PA, DEFAULT)), PA))
        .anyMatch(p -> p.contains("DEFAULT"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsDuplicatedGroupsRegardlessOfOrder() {
    assertThat(matrixProblems(List.of(List.of(PA, GSP), List.of(GSP, PA)), PA, GSP))
        .anyMatch(p -> p.contains("is duplicated"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsTypeNotAllowedByProduct() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)), PA, GSP);
    product.setInstitutionTypesAllowed(List.of("pa"));

    assertThat(strictRules().validate(product))
        .anyMatch(p -> p.contains("GSP is not in institutionTypesAllowed"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsTypeWithoutContract() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)), PA, GSP);
    product.setContracts(product.getContracts().subList(0, 1));

    assertThat(strictRules().validate(product))
        .anyMatch(p -> p.contains("GSP has no enabled CONTRACT"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsTypeWithoutRoleMappings() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)), PA, GSP);
    product.setRoleMappings(product.getRoleMappings().subList(0, 1));

    assertThat(strictRules().validate(product))
        .anyMatch(p -> p.contains("GSP has no roleMappings"));
  }

  @Test
  void compatibleInstitutionTypes_rejectsMoreThanOneEnabledContractPerType() {
    assertThat(matrixProblems(List.of(List.of(PA, GSP)), PA, PA, GSP))
        .anyMatch(p -> p.contains("more than one enabled CONTRACT"));
    assertThat(matrixProblems(List.of(List.of(PA, GSP)), PA, DEFAULT, DEFAULT))
        .anyMatch(p -> p.contains("more than one enabled CONTRACT"));
  }

  @Test
  void compatibleInstitutionTypes_acceptsDefaultFallbackForContractsAndRoles() {
    assertThat(matrixProblems(List.of(List.of(PA, GSP)), PA, DEFAULT)).isEmpty();
  }

  @Test
  void institutionTypeCompatibility_isSymmetricWithinGroupsAndNotTransitiveAcrossGroups() {
    InstitutionTypeCompatibility compatibility =
        InstitutionTypeCompatibility.of(List.of(List.of(PA, GSP, PSP), List.of(PSP, SA)));

    assertThat(compatibility.isCompatible(PA, PSP)).isTrue();
    assertThat(compatibility.isCompatible(GSP, PA)).isTrue();
    assertThat(compatibility.isCompatible(SA, PSP)).isTrue();
    assertThat(compatibility.isCompatible(PA, SA)).isFalse();
    assertThat(compatibility.isCompatible(PA, PA)).isFalse();
  }

  @Test
  void compatibleInstitutionTypes_rejectsNullGroup() {
    List<List<InstitutionType>> groups = new ArrayList<>();
    groups.add(null);

    assertThat(matrixProblems(groups)).anyMatch(p -> p.contains("at least 2"));
  }

  @Test
  void compatibleInstitutionTypes_ignoresNullEntriesAndNonMatchingContracts() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)), PA, GSP);
    ContractTemplateConfig disabled =
        ContractTemplateConfig.builder()
            .contractType(ContractType.CONTRACT)
            .enabled(false)
            .institutionType(PA)
            .build();
    ContractTemplateConfig attachment =
        ContractTemplateConfig.builder()
            .contractType(ContractType.ATTACHMENT)
            .enabled(true)
            .institutionType(PA)
            .build();
    List<ContractTemplateConfig> contracts = new ArrayList<>(product.getContracts());
    contracts.add(null);
    contracts.add(disabled);
    contracts.add(attachment);
    product.setContracts(contracts);
    List<RoleMapping> roles = new ArrayList<>(product.getRoleMappings());
    roles.add(null);
    product.setRoleMappings(roles);

    assertThat(strictRules().validate(product)).isEmpty();
  }

  @Test
  void compatibleInstitutionTypes_treatsMissingInstitutionTypeAsDefault() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)), PA, GSP);
    product.setContracts(
        List.of(
            ContractTemplateConfig.builder()
                .contractType(ContractType.CONTRACT)
                .enabled(true)
                .build()));
    product.setRoleMappings(List.of(RoleMapping.builder().build()));

    assertThat(strictRules().validate(product)).isEmpty();
  }

  @Test
  void compatibleInstitutionTypes_reportsMissingContractsAndRolesWhenUnset() {
    Product product = matrixProduct(List.of(List.of(PA, GSP)));
    product.setContracts(null);
    product.setRoleMappings(null);

    assertThat(strictRules().validate(product))
        .anyMatch(p -> p.contains("PA has no enabled CONTRACT"))
        .anyMatch(p -> p.contains("PA has no roleMappings"));
  }

  @Test
  void institutionTypeCompatibility_isEmptyWithoutGroups() {
    assertThat(InstitutionTypeCompatibility.of(null).isEmpty()).isTrue();
    assertThat(InstitutionTypeCompatibility.of(List.of()).isEmpty()).isTrue();
    assertThat(InstitutionTypeCompatibility.of(List.of(List.of(PA, GSP))).isEmpty()).isFalse();
  }

  @Test
  void institutionTypeCompatibility_ignoresNullGroupsAndTypes() {
    List<List<InstitutionType>> groups = new ArrayList<>();
    groups.add(null);
    groups.add(Arrays.asList(PA, null, GSP));
    InstitutionTypeCompatibility compatibility = InstitutionTypeCompatibility.of(groups);

    assertThat(compatibility.isCompatible(PA, GSP)).isTrue();
    assertThat(compatibility.isCompatible(PA, null)).isFalse();
    assertThat(compatibility.isCompatible(null, PA)).isFalse();
  }

  @Test
  void institutionTypeCompatibility_returnsActiveTypesBlockingTheCandidate() {
    InstitutionTypeCompatibility compatibility =
        InstitutionTypeCompatibility.of(List.of(List.of(PA, GSP)));

    assertThat(compatibility.blockingTypes(PA, List.of(GSP))).isEmpty();
    assertThat(compatibility.blockingTypes(PA, List.of(GSP, SA, PA)))
        .containsExactlyInAnyOrder(SA, PA);
  }

  private static DelegationRule delegationRule(
      DelegationType type, List<InstitutionType> from, List<InstitutionType> to) {
    return DelegationRule.builder()
        .delegationType(type)
        .fromInstitutionTypes(from)
        .toInstitutionTypes(to)
        .build();
  }

  private static List<String> delegationProblems(DelegationRule... rules) {
    return strictRules()
        .validate(
            Product.builder().productId("prod-test").delegationRules(Arrays.asList(rules)).build());
  }

  @Test
  void delegationRules_absentOrEmptyIsIgnored() {
    assertThat(strictRules().validate(Product.builder().productId("prod-test").build())).isEmpty();
    assertThat(delegationProblems()).isEmpty();
  }

  @Test
  void delegationRules_acceptsRulesConstrainingOneOrBothSides() {
    assertThat(
            delegationProblems(
                delegationRule(DelegationType.PT, List.of(PA, GSP), List.of(PT)),
                delegationRule(DelegationType.MEMBERSHIP, List.of(PSP), null),
                delegationRule(
                    DelegationType.RECIPIENT, List.of(), List.of(PSP, InstitutionType.TSP))))
        .isEmpty();
  }

  @Test
  void delegationRules_rejectsMalformedRules() {
    assertThat(
            delegationProblems(
                null,
                delegationRule(null, List.of(PA), null),
                delegationRule(DelegationType.PT, List.of(PA), null),
                delegationRule(DelegationType.PT, null, List.of(PT)),
                delegationRule(DelegationType.AOO, null, List.of()),
                delegationRule(DelegationType.EA, List.of(PA, DEFAULT), List.of(PA, PA))))
        .containsExactly(
            "delegationRules entry without delegationType (missing or unknown)",
            "delegationRules entry without delegationType (missing or unknown)",
            "delegationRules PT is duplicated",
            "delegationRules AOO has neither fromInstitutionTypes nor toInstitutionTypes",
            "delegationRules EA fromInstitutionTypes contains a missing, unknown or DEFAULT"
                + " institution type",
            "delegationRules EA toInstitutionTypes contains duplicated types");
  }

  @Test
  void delegationRules_failSaveInStrictModeAndOnlyWarnOtherwise() {
    Product product =
        Product.builder()
            .productId("prod-test")
            .delegationRules(List.of(delegationRule(DelegationType.PT, null, null)))
            .build();

    assertThatThrownBy(() -> strictRules().enforce(product))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessageContaining("delegationRules PT has neither");
    assertThatCode(() -> rules(ValidationMode.WARN).enforce(product)).doesNotThrowAnyException();
  }

  @Test
  void delegationType_isReadIgnoringCaseAndSpacesAndUnknownValuesBecomeNull() throws Exception {
    ObjectMapper mapper = new ObjectMapper();

    DelegationRule rule =
        mapper.readValue(
            "{\"delegationType\":\" membership \",\"fromInstitutionTypes\":[\"psp\"]}",
            DelegationRule.class);
    assertThat(rule.getDelegationType()).isEqualTo(DelegationType.MEMBERSHIP);
    assertThat(rule.getFromInstitutionTypes()).containsExactly(PSP);
    assertThat(
            mapper
                .readValue("{\"delegationType\":\"MEMBERSHP\"}", DelegationRule.class)
                .getDelegationType())
        .isNull();
  }
}
