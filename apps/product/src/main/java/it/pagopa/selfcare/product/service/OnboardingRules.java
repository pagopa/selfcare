package it.pagopa.selfcare.product.service;

import it.pagopa.selfcare.product.config.OnboardingRulesConfig;
import it.pagopa.selfcare.product.config.OnboardingRulesConfig.ValidationMode;
import it.pagopa.selfcare.product.exception.InvalidRequestException;
import it.pagopa.selfcare.product.model.ContractTemplateConfig;
import it.pagopa.selfcare.product.model.DelegationRule;
import it.pagopa.selfcare.product.model.OriginEntry;
import it.pagopa.selfcare.product.model.Product;
import it.pagopa.selfcare.product.model.RoleMapping;
import it.pagopa.selfcare.product.model.WorkflowRule;
import it.pagopa.selfcare.product.model.enums.ContractType;
import it.pagopa.selfcare.product.model.enums.DelegationType;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import it.pagopa.selfcare.product.model.enums.OnboardingType;
import it.pagopa.selfcare.product.model.enums.Origin;
import it.pagopa.selfcare.product.model.enums.WorkflowType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.codehaus.plexus.util.StringUtils;
import org.owasp.encoder.Encode;

/**
 * Single source of truth for the onboarding admission rules: which (institutionType, origin) pairs
 * can join a product, through which channel and with which workflow.
 *
 * <p>Rules combine the platform-wide {@link OnboardingRulesConfig} (origin coherence, workflows
 * admitted per origin) with the product configuration ({@code institutionOrigins}, {@code
 * workflowRules}, {@code signingConfiguration}, {@code parentId}). The same rules are used to
 * decide a single onboarding and to validate a product configuration when it is saved, so a
 * product that passes validation cannot produce an inconsistent decision.
 */
@Slf4j
@ApplicationScoped
public class OnboardingRules {

  static final String ORIGIN_MISMATCH =
      "InstitutionType '%s' is not allowed for origin '%s'. Allowed institution types: [%s]";
  static final String INVALID_RULES = "Invalid onboarding rules for product %s: %s";
  private static final String ORIGINS_PREFIX = "institutionOrigins ";
  private static final String WORKFLOW_RULES_PREFIX = "workflowRules ";
  private static final String DELEGATION_RULES_PREFIX = "delegationRules ";
  private static final String DUPLICATED_SUFFIX = " is duplicated";

  private final OnboardingRulesConfig config;

  @Inject
  public OnboardingRules(OnboardingRulesConfig config) {
    this.config = config;
  }

  /**
   * A listed pair is self-onboardable unless {@code selfOnboarding} is explicitly {@code false}.
   */
  public static boolean isSelfOnboardingAllowed(OriginEntry entry) {
    return !Boolean.FALSE.equals(entry.getSelfOnboarding());
  }

  /**
   * Checks that the origin can provide the institution type (e.g. IPA cannot provide SA).
   *
   * @return the error message when the pair is incoherent, empty otherwise or when the origin has
   *     no configured constraint
   */
  public Optional<String> checkOriginCoherence(InstitutionType institutionType, Origin origin) {
    Set<InstitutionType> allowed = config.allowedInstitutionTypes().get(origin);
    if (Objects.isNull(allowed) || allowed.contains(institutionType)) {
      return Optional.empty();
    }
    String allowedTypes = allowed.stream().map(Enum::name).sorted().collect(Collectors.joining(", "));
    return Optional.of(
        String.format(ORIGIN_MISMATCH, institutionType.name(), origin.name(), allowedTypes));
  }

  /** Returns the {@code institutionOrigins} entry matching the pair, if any. */
  public Optional<OriginEntry> findOriginEntry(
      Product product, InstitutionType institutionType, Origin origin) {
    return Optional.ofNullable(product.getInstitutionOrigins()).orElse(List.of()).stream()
        .filter(entry -> institutionType == entry.getInstitutionType())
        .filter(entry -> origin == entry.getOrigin())
        .findFirst();
  }

  /**
   * Resolves the workflow of an onboarding whose workflow is not imposed by the operation. The
   * first matching rule wins:
   *
   * <ol>
   *   <li>institution type PT: {@code FOR_APPROVE_PT};
   *   <li>aggregator: {@code CONTRACT_REGISTRATION_AGGREGATOR};
   *   <li>more than one required signature: {@code CONTRACT_WITH_COUNTERSIGNATURE};
   *   <li>product with a parent: {@code CONTRACT_REGISTRATION};
   *   <li>the {@code workflowRules} entry matching the pair.
   * </ol>
   *
   * @return the workflow, empty when none of the rules applies
   */
  public Optional<WorkflowType> resolveWorkflowType(
      Product product, InstitutionType institutionType, Origin origin, boolean aggregator) {
    if (InstitutionType.PT == institutionType) {
      return Optional.of(WorkflowType.FOR_APPROVE_PT);
    }
    if (aggregator) {
      return Optional.of(WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR);
    }
    if (Objects.nonNull(product.getSigningConfiguration())
        && product.getSigningConfiguration().getRequiredSignatures() > 1) {
      return Optional.of(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    }
    if (hasParent(product)) {
      return Optional.of(WorkflowType.CONTRACT_REGISTRATION);
    }
    return Optional.ofNullable(product.getWorkflowRules()).orElse(List.of()).stream()
        .filter(rule -> institutionType == rule.getInstitutionType())
        .filter(rule -> origin == rule.getOrigin())
        .map(WorkflowRule::getWorkflowType)
        .filter(Objects::nonNull)
        .findFirst();
  }

  /**
   * Checks the workflow against the workflows admitted for the origin. Products with a parent are
   * not checked, as their workflow follows the parent onboarding.
   */
  public boolean isWorkflowAllowedForOrigin(
      Product product, Origin origin, WorkflowType workflowType) {
    if (hasParent(product)) {
      return true;
    }
    Set<WorkflowType> allowed = config.allowedWorkflowTypes().get(origin);
    return Objects.isNull(allowed) || allowed.contains(workflowType);
  }

  /**
   * Validates the onboarding configuration of a product.
   *
   * @return the problems found, empty when the configuration is coherent
   */
  public List<String> validate(Product product) {
    List<String> problems = new ArrayList<>();
    Set<String> pairs = new HashSet<>();
    for (OriginEntry entry : Optional.ofNullable(product.getInstitutionOrigins()).orElse(List.of())) {
      validateOriginEntry(product, entry, pairs, problems);
    }
    Set<String> rulePairs = new HashSet<>();
    for (WorkflowRule rule : Optional.ofNullable(product.getWorkflowRules()).orElse(List.of())) {
      validateWorkflowRule(rule, pairs, rulePairs, problems);
    }
    validateCompatibleInstitutionTypes(product, problems);
    validateDelegationRules(product, problems);
    return problems;
  }

  /**
   * Validates the product and, depending on {@link OnboardingRulesConfig#validationMode()}, logs
   * the problems (WARN) or rejects the product with {@link InvalidRequestException}, mapped to 400
   * (STRICT).
   */
  public void enforce(Product product) {
    List<String> problems = validate(product);
    if (problems.isEmpty()) {
      return;
    }
    String message =
        String.format(
            INVALID_RULES, Encode.forJava(product.getProductId()), String.join("; ", problems));
    if (ValidationMode.STRICT == config.validationMode()) {
      throw new InvalidRequestException(message);
    }
    log.warn(message);
  }

  private void validateOriginEntry(
      Product product, OriginEntry entry, Set<String> pairs, List<String> problems) {
    InstitutionType institutionType = entry.getInstitutionType();
    Origin origin = entry.getOrigin();
    if (Objects.isNull(institutionType) || Objects.isNull(origin)) {
      problems.add(ORIGINS_PREFIX + "entry without institutionType or origin");
      return;
    }
    String pair = institutionType + "/" + origin;
    if (!pairs.add(pair)) {
      problems.add(ORIGINS_PREFIX + pair + DUPLICATED_SUFFIX);
    }
    checkOriginCoherence(institutionType, origin)
        .ifPresent(message -> problems.add(ORIGINS_PREFIX + pair + ": " + message));
    if (!isSelfOnboardingAllowed(entry)) {
      return;
    }
    Optional<WorkflowType> workflowType =
        resolveWorkflowType(product, institutionType, origin, false);
    if (workflowType.isEmpty()) {
      problems.add(ORIGINS_PREFIX + pair + " is self-onboardable but has no workflow");
    } else if (!isWorkflowAllowedForOrigin(product, origin, workflowType.get())) {
      problems.add(
          ORIGINS_PREFIX
              + pair
              + " resolves workflow "
              + workflowType.get()
              + " not allowed for origin "
              + origin);
    }
  }

  private void validateWorkflowRule(
      WorkflowRule rule, Set<String> pairs, Set<String> rulePairs, List<String> problems) {
    if (Objects.isNull(rule.getInstitutionType())
        || Objects.isNull(rule.getOrigin())
        || Objects.isNull(rule.getWorkflowType())) {
      problems.add(WORKFLOW_RULES_PREFIX + "entry without institutionType, origin or workflowType");
      return;
    }
    String pair = rule.getInstitutionType() + "/" + rule.getOrigin();
    if (!rulePairs.add(pair)) {
      problems.add(WORKFLOW_RULES_PREFIX + pair + DUPLICATED_SUFFIX);
    }
    if (!pairs.contains(pair)) {
      problems.add(WORKFLOW_RULES_PREFIX + pair + " has no institutionOrigins entry");
    }
  }

  /**
   * Validates {@code compatibleInstitutionTypes}. Skipped when absent or empty, so products
   * without the matrix keep their configuration untouched.
   */
  private void validateCompatibleInstitutionTypes(Product product, List<String> problems) {
    List<List<InstitutionType>> groups = product.getCompatibleInstitutionTypes();
    if (Objects.isNull(groups) || groups.isEmpty()) {
      return;
    }
    Set<String> allowed = allowedInstitutionTypeNames(product);
    Set<Set<InstitutionType>> seenGroups = new HashSet<>();
    Set<InstitutionType> matrixTypes = EnumSet.noneOf(InstitutionType.class);

    for (List<InstitutionType> group : groups) {
      String structuralProblem = structuralProblem(group);
      if (Objects.nonNull(structuralProblem)) {
        problems.add(matrixProblem("group " + group + " " + structuralProblem));
        continue;
      }
      Set<InstitutionType> types = EnumSet.copyOf(group);
      if (!seenGroups.add(types)) {
        problems.add(matrixProblem("group " + group + DUPLICATED_SUFFIX));
      }
      if (!allowed.isEmpty()) {
        types.stream()
            .filter(type -> !allowed.contains(type.name()))
            .forEach(
                type ->
                    problems.add(
                        matrixProblem("type " + type + " is not in institutionTypesAllowed")));
      }
      matrixTypes.addAll(types);
    }
    validateContracts(product, matrixTypes, problems);
    validateRoleMappings(product, matrixTypes, problems);
  }

  private static Set<String> allowedInstitutionTypeNames(Product product) {
    return Optional.ofNullable(product.getInstitutionTypesAllowed()).orElse(List.of()).stream()
        .map(type -> type.toUpperCase(Locale.ROOT))
        .collect(Collectors.toSet());
  }

  /** Returns why the group is malformed, or {@code null} when it is valid. */
  private static String structuralProblem(List<InstitutionType> group) {
    if (Objects.isNull(group) || group.size() < 2) {
      return "must have at least 2 types";
    }
    // unknown values are deserialized as DEFAULT, so DEFAULT here means an invalid type
    if (group.stream().anyMatch(type -> normalize(type) == InstitutionType.DEFAULT)) {
      return "contains a missing, unknown or DEFAULT institution type";
    }
    if (EnumSet.copyOf(group).size() != group.size()) {
      return "contains duplicated types";
    }
    return null;
  }

  private void validateContracts(
      Product product, Set<InstitutionType> matrixTypes, List<String> problems) {
    Set<InstitutionType> covered = EnumSet.noneOf(InstitutionType.class);
    Set<ContractKey> seen = new HashSet<>();
    for (ContractTemplateConfig contract :
        Optional.ofNullable(product.getContracts()).orElse(List.of())) {
      if (!isEnabledContract(contract)) {
        continue;
      }
      InstitutionType type = normalize(contract.getInstitutionType());
      covered.add(type);
      boolean relevant = type == InstitutionType.DEFAULT || matrixTypes.contains(type);
      if (relevant && !seen.add(new ContractKey(type, contract.getOnboardingType()))) {
        problems.add(
            "contracts: more than one enabled CONTRACT for institutionType "
                + type
                + " and onboardingType "
                + contract.getOnboardingType());
      }
    }
    reportUncovered(matrixTypes, covered, "has no enabled CONTRACT", problems);
  }

  private void validateRoleMappings(
      Product product, Set<InstitutionType> matrixTypes, List<String> problems) {
    Set<InstitutionType> covered = EnumSet.noneOf(InstitutionType.class);
    List<RoleMapping> roleMappings =
        Optional.ofNullable(product.getRoleMappings()).orElse(List.of());
    for (RoleMapping roleMapping : roleMappings) {
      if (Objects.nonNull(roleMapping)) {
        covered.add(normalize(roleMapping.getInstitutionType()));
      }
    }
    reportUncovered(matrixTypes, covered, "has no roleMappings", problems);
  }

  /** A type is covered by its own configuration or by the {@code DEFAULT} fallback. */
  private static void reportUncovered(
      Set<InstitutionType> required,
      Set<InstitutionType> covered,
      String detail,
      List<String> problems) {
    if (covered.contains(InstitutionType.DEFAULT)) {
      return;
    }
    required.stream()
        .filter(type -> !covered.contains(type))
        .forEach(type -> problems.add(matrixProblem("type " + type + " " + detail)));
  }

  private static boolean isEnabledContract(ContractTemplateConfig contract) {
    return Objects.nonNull(contract)
        && ContractType.CONTRACT == contract.getContractType()
        && contract.isEnabled();
  }

  private static String matrixProblem(String detail) {
    return "compatibleInstitutionTypes " + detail;
  }

  /**
   * Validates {@code delegationRules}: one rule per delegation type, constraining at least one side
   * with valid, non-repeated institution types. Skipped when absent or empty.
   */
  private static void validateDelegationRules(Product product, List<String> problems) {
    List<DelegationRule> rules = product.getDelegationRules();
    if (Objects.isNull(rules) || rules.isEmpty()) {
      return;
    }
    Set<DelegationType> seen = EnumSet.noneOf(DelegationType.class);
    for (DelegationRule rule : rules) {
      if (Objects.isNull(rule) || Objects.isNull(rule.getDelegationType())) {
        problems.add(DELEGATION_RULES_PREFIX + "entry without delegationType (missing or unknown)");
        continue;
      }
      DelegationType type = rule.getDelegationType();
      if (!seen.add(type)) {
        problems.add(DELEGATION_RULES_PREFIX + type + DUPLICATED_SUFFIX);
      }
      List<InstitutionType> from = rule.getFromInstitutionTypes();
      List<InstitutionType> to = rule.getToInstitutionTypes();
      if (isNullOrEmpty(from) && isNullOrEmpty(to)) {
        problems.add(
            DELEGATION_RULES_PREFIX
                + type
                + " has neither fromInstitutionTypes nor toInstitutionTypes");
      }
      validateDelegationSide(type, "fromInstitutionTypes", from, problems);
      validateDelegationSide(type, "toInstitutionTypes", to, problems);
    }
  }

  private static void validateDelegationSide(
      DelegationType type, String side, List<InstitutionType> types, List<String> problems) {
    if (isNullOrEmpty(types)) {
      return;
    }
    // unknown values are deserialized as DEFAULT, so DEFAULT here means an invalid type
    if (types.stream().anyMatch(t -> normalize(t) == InstitutionType.DEFAULT)) {
      problems.add(
          DELEGATION_RULES_PREFIX
              + type
              + " "
              + side
              + " contains a missing, unknown or DEFAULT institution type");
      return;
    }
    if (EnumSet.copyOf(types).size() != types.size()) {
      problems.add(DELEGATION_RULES_PREFIX + type + " " + side + " contains duplicated types");
    }
  }

  private static boolean isNullOrEmpty(List<?> values) {
    return Objects.isNull(values) || values.isEmpty();
  }

  private record ContractKey(InstitutionType institutionType, OnboardingType onboardingType) {}

  private static InstitutionType normalize(InstitutionType type) {
    return Objects.isNull(type) ? InstitutionType.DEFAULT : type;
  }

  private static boolean hasParent(Product product) {
    return StringUtils.isNotBlank(product.getParentId());
  }
}
