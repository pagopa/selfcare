package it.pagopa.selfcare.onboarding.service.helper;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.controller.request.AggregateInstitutionRequest;
import it.pagopa.selfcare.onboarding.controller.request.UserRequest;
import it.pagopa.selfcare.onboarding.controller.response.InstitutionResponse;
import it.pagopa.selfcare.onboarding.controller.response.OnboardingResponse;
import it.pagopa.selfcare.onboarding.entity.Billing;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.registry.RegistryResourceFactory;
import it.pagopa.selfcare.onboarding.exception.IncrementRequiredException;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.OnboardingNotAllowedException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.InstitutionMapper;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.util.InstitutionTypeCompatibility;
import it.pagopa.selfcare.onboarding.util.QueryUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.openapi.quarkus.product_json.model.Features;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.user_registry_json.api.UserApi;
import org.openapi.quarkus.user_registry_json.model.UserSearchDto;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED;
import static it.pagopa.selfcare.onboarding.constants.CustomError.*;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.*;

/**
 * Provides validation logic for onboarding, including duplicate checks, tax-code and role
 * validation, aggregate validation, and product permissions.
 */
@Slf4j
@ApplicationScoped
public class OnboardingValidationHelper {

    private static final Pattern INDIVIDUAL_CF_PATTERN =
            Pattern.compile("^[A-Z]{6}\\d{2}[A-Z]\\d{2}[A-Z]\\d{3}[A-Z]$");
    private static final List<Object> CENTRAL_ENTITY_SUBUNIT_CODES =
            Collections.unmodifiableList(Arrays.asList(null, ""));

    /**
     * Institution types for which the recipient code (SDI) is never required, regardless of the
     * product flag {@code features.requiredRecipientCode}.
     */
    private static final Set<InstitutionType> RECIPIENT_CODE_EXEMPT_INSTITUTION_TYPES =
            EnumSet.of(InstitutionType.PT);
  private static final String MATRIX_LOG_CONTEXT = "ProductId: {}, TaxCode: {}, Candidate Type: {}, Active Types: {}";

  @Inject
    it.pagopa.selfcare.onboarding.service.ProductService productService;

    @RestClient
    @Inject
    UserApi userRegistryApi;

    @Inject
    OnboardingMapper onboardingMapper;

    @Inject
    RegistryResourceFactory registryResourceFactory;

    @Inject
    InstitutionMapper institutionMapper;

    @Inject
    OnboardingRepository onboardingRepository;

    /**
     * Rejects incomplete geographic data only for institutions routed through the SELC registry.
     * PA and private-person institutions keep their existing behavior.
     */
    public Uni<Void> validateGeographicData(Institution institution) {
        if (institution == null
                || InstitutionType.PA.equals(institution.getInstitutionType())
                || InstitutionType.PRV_PF.equals(institution.getInstitutionType())
                || !RegistryResourceFactory.effectiveOrigin(institution.getOrigin()).equals(Origin.SELC)) {
            return Uni.createFrom().voidItem();
        }

        List<String> missingFields = new ArrayList<>();
        if (StringUtils.isBlank(institution.getCity())) {
            missingFields.add("city");
        }
        if (StringUtils.isBlank(institution.getCounty())) {
            missingFields.add("county");
        }
        if (StringUtils.isBlank(institution.getCountry())) {
            missingFields.add("country");
        }
        if (StringUtils.isBlank(institution.getIstatCode())) {
            missingFields.add("istatCode");
        }

        if (missingFields.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        return Uni.createFrom().failure(new InvalidRequestException(
                String.format(INSTITUTION_GEOGRAPHIC_DATA_REQUIRED.getMessage(), String.join(", ", missingFields)),
                INSTITUTION_GEOGRAPHIC_DATA_REQUIRED.getCode()));
    }

    // -------------------------------------------------------------------------
    // Verifica duplicati onboarding
    // -------------------------------------------------------------------------

  /**
   * Validates that the parent product is already onboarded, when present, and that the requested
   * product does not conflict with an existing onboarding.
   *
   * @param institution the institution being onboarded
   * @param parentProduct the parent product, or {@code null} when the product has no parent
   * @param product the product being validated
   * @return a {@link Uni} that completes when both checks pass or fails with the relevant
   *         validation exception
   */
  public Uni<Void> verifyAlreadyOnboarding(Institution institution, ProductResponse parentProduct, ProductResponse product) {
    return verifyParentOnboarded(institution, parentProduct).chain(() -> verifyProductNotOnboarded(institution, product));
  }

  /**
   * Resolves the product's parent, then validates the parent prerequisite and the product itself.
   *
   * @param institution the institution being onboarded
   * @param product the product being validated
   * @return a {@link Uni} that completes when validation passes or fails with the relevant
   *         validation exception
   */
  public Uni<Void> verifyAlreadyOnboarding(Institution institution, ProductResponse product) {
    return resolveParentProduct(product)
      .chain(parent -> verifyAlreadyOnboarding(institution, parent, product));
  }

  /**
   * Ensures the parent product is allowed for the institution and has a completed onboarding.
   *
   * @param institution the institution being onboarded
   * @param parentProduct the parent product, or {@code null} when no parent is required
   * @return a {@link Uni} that completes when the parent prerequisite passes or fails when it does
   *         not
   */
  private Uni<Void> verifyParentOnboarded(Institution institution, ProductResponse parentProduct) {
    if (parentProduct == null) {
      return Uni.createFrom().voidItem();
    }
    return ensureProductAllowed(institution.getTaxCode(), institution.getSubunitCode(), parentProduct)
      .chain(ignored -> findCompletedOnboardings(institution, parentProduct.getProductId())
        .chain(onboardings -> onboardings.isEmpty()
          ? Uni.createFrom().failure(getParentNotOnboardedFailure(institution, parentProduct))
          : Uni.createFrom().voidItem())).replaceWithVoid();
  }


  /**
   * Ensures the product is allowed for the institution and does not have a blocking completed
   * onboarding already in progress.
   *
   * @param institution the institution being onboarded
   * @param product the product being validated
   * @return a {@link Uni} that completes when no blocking onboarding exists or fails with a
   *         conflict exception
   */
  private Uni<Void> verifyProductNotOnboarded(Institution institution, ProductResponse product) {
    String productId = product.getProductId();
    return ensureProductAllowed(institution.getTaxCode(), institution.getSubunitCode(), product)
            .chain(allowedProduct -> findCompletedOnboardings(institution, productId)
              .chain(onboardings -> isBlockedByActiveOnboardings(onboardings, institution.getInstitutionType(), product, institution.getTaxCode()) ?
                Uni.createFrom().failure(createProductAlreadyOnboardedException(product, institution))
                : Uni.createFrom().voidItem()
                )
            );
  }

  /**
   * Resolves the parent product when the given product declares a parent identifier.
   *
   * @param product the product whose parent should be resolved
   * @return a {@link Uni} containing the parent product, or {@code null} when no parent is
   *         declared or the product service returns no parent
   */
  public Uni<ProductResponse> resolveParentProduct(ProductResponse product) {
    String productParentId = product.getParentId();
    if(Optional.ofNullable(productParentId).isEmpty()) {
      return Uni.createFrom().nullItem();
    }
    return productService.getValidProduct(productParentId);
  }

  /**
   * Creates the validation exception used when an institution has not completed onboarding for a
   * required parent product.
   *
   * @param institution the institution missing the parent onboarding
   * @param parentProduct the required parent product
   * @return the corresponding invalid-request exception
   */
  private static InvalidRequestException getParentNotOnboardedFailure(Institution institution, ProductResponse parentProduct) {
    return
      new InvalidRequestException(
        String.format(PARENT_PRODUCT_NOT_ONBOARDED.getMessage(),
          parentProduct.getProductId(), institution.getTaxCode()),
        PARENT_PRODUCT_NOT_ONBOARDED.getCode());
  }

    /**
     * Checks whether a referenced onboarding is absent and validates that its product is allowed.
     * When a parent product is supplied, the parent is checked first and a conflict falls back to
     * checking the requested product.
     *
     * @param onboarding the onboarding containing the reference and institution data
     * @param productId the requested product identifier
     * @param productParentId the parent product identifier, or {@code null} when there is no parent
     * @return a {@link Uni} containing {@code true} when the reference is valid
     */
  public Uni<Boolean> verifyOnboardingNotExistForProductAndProductParent(
            Onboarding onboarding, String productId, String productParentId) {
        return Objects.nonNull(productParentId)
                ? checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productParentId)
                        .onFailure(ResourceConflictException.class)
                        .recoverWithUni(ignore -> checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productId))
                : checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productId);
    }

    /**
     * Handles a product conflict while importing an onboarding, allowing the supported aggregator
     * confirmation case and requiring an increment for other existing onboarding types.
     *
     * @param onboarding the onboarding being imported
     * @param product the product involved in the conflict
     * @return a {@link Uni} containing the product when the conflict can be ignored, or failing
     *         with the appropriate conflict or increment-required exception
     */
    public Uni<ProductResponse> handleConflictForImport(Onboarding onboarding, ProductResponse product) {
        log.info("Handling conflict for import: institutionTaxCode: {}, productId: {}, isAggregator: {}",
                onboarding.getInstitution().getTaxCode(), product.getProductId(), onboarding.getIsAggregator());
        if (!isAggregatorProdIo(onboarding)) {
            return Uni.createFrom().failure(createProductAlreadyOnboardedException(product, onboarding.getInstitution()));
        }
        Institution institution = onboarding.getInstitution();
        String origin = institution.getOrigin() != null ? institution.getOrigin().getValue() : null;
        return verifyOnboarding(institution.getTaxCode(), institution.getSubunitCode(),
                        origin, institution.getOriginId(), COMPLETED, product.getProductId(), institution.getInstitutionType())
                .onItem().transformToUni(responses -> {
                    boolean hasNonConfirmationAggregate = responses.stream()
                            .anyMatch(r -> !Objects.equals(r.getWorkflowType(),
                                    it.pagopa.selfcare.onboarding.common.WorkflowType.CONFIRMATION_AGGREGATE.name()));
                    if (hasNonConfirmationAggregate) {
                        log.info("Found onboarding with workflowType != {}, taxCode: {}",
                                it.pagopa.selfcare.onboarding.common.WorkflowType.CONFIRMATION_AGGREGATE.name(),
                                institution.getTaxCode());
                        return Uni.createFrom().failure(createIncrementRequiredException(product, institution));
                    }
                    log.info("All onboardings are {}, ignoring conflict for taxCode: {}",
                            it.pagopa.selfcare.onboarding.common.WorkflowType.CONFIRMATION_AGGREGATE.name(),
                            institution.getTaxCode());
                    return Uni.createFrom().item(product);
                });
    }

    // -------------------------------------------------------------------------
    // Validazione utenti e ruoli
    // -------------------------------------------------------------------------

    /**
     * Consistency check on user identity across the MANAGER and DELEGATE roles: for any given
     * {@code taxCode} appearing in the request, all associated {@code email}s must be identical.
     *
     * <p><b>What this method does NOT check:</b> it does <em>not</em> enforce that MANAGER and
     * DELEGATE must be different people — the same {@code (taxCode, email)} pair may appear as
     * both MANAGER and DELEGATE without triggering an error. That business rule is delegated to
     * {@link #verifySameUserManagerAndDelegate(List, ProductResponse)}, which is product-aware.
     *
     * <p>Failure yields {@code VALIDATION_USER_BY_TAXCODE} ("Different emails cannot exist for
     * the same tax code (MANAGER/DELEGATE)").</p>
     */
    public Uni<Void> verifyAllowManagerAsDelegate(List<UserRequest> userRequests) {
        log.info("Starting verifyAllowManagerAsDelegate");
        boolean ok = userRequests.stream()
                .filter(u -> u.getRole() == PartyRole.MANAGER || u.getRole() == PartyRole.DELEGATE)
                .filter(u -> u.getTaxCode() != null && !u.getTaxCode().isBlank())
                .filter(u -> u.getEmail() != null && !u.getEmail().isBlank())
                .collect(Collectors.groupingBy(
                        u -> u.getTaxCode().trim().toLowerCase(),
                        Collectors.mapping(u -> u.getEmail().trim().toLowerCase(), Collectors.toSet())))
                .values().stream()
                .allMatch(emails -> emails.size() <= 1);

        if (!ok) {
            return Uni.createFrom().failure(new InvalidRequestException(
                    VALIDATION_USER_BY_TAXCODE.getMessage(), VALIDATION_USER_BY_TAXCODE.getCode()));
        }
        return Uni.createFrom().voidItem();
    }

    /**
     * Verifies that no user is duplicated across the MANAGER
     * and DELEGATE roles when the product does not allow it.
     *
     * <p>Two users are considered the "same" when EITHER their {@code taxCode} OR their
     * {@code email} match. The check is therefore equivalent to
     * looking for any duplicate taxCode OR any duplicate email in the combined MANAGER + DELEGATE
     * set. If the product flag {@code features.allowSameUserManagerAndDelegate} is {@code true},
     * the validation is skipped.
     *
     * @param userRequests the users provided for the onboarding
     * @param product      the product configuration
     * @return a {@link Uni} that fails with {@link InvalidRequestException} when the constraint
     *         is violated, completes with {@code void} otherwise
     */
    public Uni<Void> verifySameUserManagerAndDelegate(List<UserRequest> userRequests, ProductResponse product) {
        String productId = product != null ? product.getProductId() : null;
        log.info("Starting verifySameUserManagerAndDelegate for productId={}", productId);

        boolean allowSameUserManagerAndDelegate = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getAllowSameUserManagerAndDelegate)
                .orElse(Boolean.FALSE);

        if (allowSameUserManagerAndDelegate || userRequests == null || userRequests.isEmpty()) {
            return Uni.createFrom().voidItem();
        }

        List<UserRequest> managerAndDelegateList = userRequests.stream()
                .filter(u -> PartyRole.MANAGER.equals(u.getRole()) || PartyRole.DELEGATE.equals(u.getRole()))
                .toList();

        boolean duplicateFound =
                hasDuplicate(managerAndDelegateList.stream().map(u -> normalize(u.getTaxCode())))
                        || hasDuplicate(managerAndDelegateList.stream().map(u -> normalize(u.getEmail())));

        if (duplicateFound) {
            log.warn("Manager and delegate (or two delegates) identify the same user for productId={} " +
                    "(taxCode match or email match)", productId);
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format(MANAGER_AND_DELEGATE_SAME_USER.getMessage(), productId),
                    MANAGER_AND_DELEGATE_SAME_USER.getCode()));
        }
        return Uni.createFrom().voidItem();
    }

    /**
     * Verifies that a recipient code is provided when the product requires it.
     *
     * <p>If the product feature {@code features.requiredRecipientCode} is {@code true}, the
     * {@code billing.recipientCode} of the request must be present (non blank); otherwise the
     * validation fails with a {@link InvalidRequestException} (HTTP 400) and a custom message.
     * When the flag is {@code false} or not set, the check is simply skipped.
     *
     * <p>The check is also skipped for institution types that never provide a recipient code
     * (see {@link #RECIPIENT_CODE_EXEMPT_INSTITUTION_TYPES}, e.g. {@link InstitutionType#PT}),
     * even when the product flag is {@code true}.
     *
     * @param onboarding the onboarding request carrying the billing information
     * @param product    the product configuration
     * @return a {@link Uni} that fails with {@link InvalidRequestException} when the recipient
     *         code is required but missing, completes with {@code void} otherwise
     */
    public Uni<Void> verifyRequiredRecipientCode(Onboarding onboarding, ProductResponse product) {
        String productId = product != null ? product.getProductId() : null;

        boolean requiredRecipientCode = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getRequiredRecipientCode)
                .orElse(Boolean.FALSE);

        if (!requiredRecipientCode) {
            return Uni.createFrom().voidItem();
        }

        InstitutionType institutionType = Optional.ofNullable(onboarding)
                .map(Onboarding::getInstitution)
                .map(Institution::getInstitutionType)
                .orElse(null);

        if (institutionType != null && RECIPIENT_CODE_EXEMPT_INSTITUTION_TYPES.contains(institutionType)) {
            log.info("Skipping recipient code check for productId={} and institutionType={}",
                    productId, institutionType);
            return Uni.createFrom().voidItem();
        }

        String recipientCode = Optional.ofNullable(onboarding)
                .map(Onboarding::getBilling)
                .map(Billing::getRecipientCode)
                .orElse(null);

        if (StringUtils.isBlank(recipientCode)) {
            log.warn("Recipient code is required but missing for productId={}", productId);
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format(RECIPIENT_CODE_REQUIRED.getMessage(), productId),
                    RECIPIENT_CODE_REQUIRED.getCode()));
        }
        return Uni.createFrom().voidItem();
    }

    /**
     * Returns {@code true} if the given stream contains at least one duplicated non-empty value
     * (case-sensitive on the already-normalized input).
     */
    private boolean hasDuplicate(Stream<String> values) {
        Set<String> seen = new HashSet<>();
        return values.filter(s -> !s.isEmpty()).anyMatch(s -> !seen.add(s));
    }

    /**
     * Normalizes a value for case-insensitive duplicate checks, treating {@code null} as empty.
     *
     * @param s the value to normalize
     * @return the trimmed, lower-case value, or an empty string when the input is {@code null}
     */
    private String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Validates that every supplied user has a role allowed for the onboarding.
     *
     * @param users the users whose roles should be checked
     * @param validRoles the roles accepted for this onboarding
     * @return a {@link Uni} containing the original users, or failing with an invalid-request
     *         exception when any role is not allowed
     */
    public Uni<List<UserRequest>> validationRole(List<UserRequest> users, List<PartyRole> validRoles) {
        List<UserRequest> invalid = users.stream().filter(u -> !validRoles.contains(u.getRole())).toList();
        if (!invalid.isEmpty()) {
            String rolesStr = invalid.stream().map(u -> u.getRole().toString()).collect(Collectors.joining(","));
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format(ROLES_NOT_ADMITTED_ERROR.getMessage(), rolesStr),
                    ROLES_NOT_ADMITTED_ERROR.getCode()));
        }
        return Uni.createFrom().item(users);
    }

    /**
     * Validates the roles of users attached to each aggregate institution.
     *
     * @param aggregates the aggregate institutions to validate
     * @param validRoles the roles accepted for each aggregate
     * @return a {@link Uni} that completes when all aggregate user roles are valid
     */
    public Uni<Void> validateUserAggregatesRoles(List<AggregateInstitutionRequest> aggregates,
                                                  List<PartyRole> validRoles) {
        log.debug("Starting validateUserAggregatesRoles");
        if (aggregates == null || aggregates.isEmpty()) {
            return Uni.createFrom().voidItem();
        }
        return Multi.createFrom().iterable(aggregates)
                .filter(a -> a.getUsers() != null && !a.getUsers().isEmpty())
                .onItem().invoke(a -> log.debug("Validating roles for aggregate: {}", a.getTaxCode()))
                .onItem().transformToUniAndMerge(a ->
                        validationRole(a.getUsers(), validRoles)
                                .onFailure().invoke(t -> log.error("Error validating roles for aggregate: {}", a.getTaxCode(), t)))
                .collect().asList().replaceWithVoid();
    }

    // -------------------------------------------------------------------------
    // Validazione tax code
    // -------------------------------------------------------------------------

    /**
     * Validates the tax code against the product's individual and company onboarding features.
     *
     * @param taxCode the institution or individual's tax code
     * @param product the product configuration that controls the allowed onboarding types
     * @throws InvalidRequestException if the corresponding onboarding type is not allowed
     */
    public void validateTaxCode(String taxCode, ProductResponse product) {
        if (StringUtils.isBlank(taxCode)) return;
        boolean isIndividual = INDIVIDUAL_CF_PATTERN.matcher(taxCode.toUpperCase(Locale.ITALY)).matches();
        boolean allowIndividual = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getAllowIndividualOnboarding)
                .orElse(Boolean.FALSE);
        boolean allowCompany = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getAllowCompanyOnboarding)
                .orElse(Boolean.FALSE);
        if (isIndividual && !allowIndividual) {
            throw new InvalidRequestException(
                    INDIVIDUAL_ONBOARDING_NOT_ALLOWED.getMessage(), INDIVIDUAL_ONBOARDING_NOT_ALLOWED.getCode());
        }
        if (!isIndividual && !allowCompany) {
            throw new InvalidRequestException(
                    COMPANY_ONBOARDING_NOT_ALLOWED.getMessage(), COMPANY_ONBOARDING_NOT_ALLOWED.getCode());
        }
    }

    // -------------------------------------------------------------------------
    // Validazione aggregati
    // -------------------------------------------------------------------------

    /**
     * Validates each aggregate institution against the registry using the supplied manager tax
     * code.
     *
     * @param aggregates the aggregate institutions to validate
     * @param managerTaxCode the manager's tax code used for registry validation
     * @return a {@link Uni} that completes when all aggregate validations succeed
     */
    public Uni<Void> validateAggregates(List<AggregateInstitutionRequest> aggregates,
                                         String managerTaxCode) {
        if (aggregates == null) return Uni.createFrom().voidItem();

        List<Uni<Void>> validations = aggregates.stream()
                .map(aggregate -> Uni.createFrom()
                        .item(registryResourceFactory.create(buildOnboardingFromAggregate(aggregate), managerTaxCode))
                        .onItem().invoke(rm -> rm.setResource(rm.retrieveInstitution()))
                        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                        .onItem().transformToUni(rm ->
                                rm.isValid()
                                        .onItem().invoke(() -> log.debug("Aggregate valid: taxCode: {}, originId: {}",
                                                aggregate.getTaxCode(), aggregate.getOriginId()))
                                        .onFailure().invoke(f -> log.warn("Aggregate validation failed: taxCode: {}, originId: {}, reason: {}",
                                                aggregate.getTaxCode(), aggregate.getOriginId(), f.getMessage()))
                                        .onFailure().recoverWithUni(Uni.createFrom()::failure))
                        .replaceWithVoid())
                .collect(Collectors.toList());

        return Uni.combine().all().unis(validations).discardItems();
    }

    // -------------------------------------------------------------------------
    // Query verifyOnboarding
    // -------------------------------------------------------------------------

    /**
     * Finds onboardings matching the institution identity, status, and product criteria.
     *
     * @param taxCode the institution tax code
     * @param subunitCode the institution subunit code
     * @param origin the institution origin
     * @param originId the identifier assigned by the origin
     * @param status the onboarding status to search for
     * @param productId the product identifier
     * @param institutionType the institution type, used to resolve personal tax codes when needed
     * @return a {@link Uni} containing the matching onboarding responses
     */
    public Uni<List<OnboardingResponse>> verifyOnboarding(
            String taxCode, String subunitCode, String origin, String originId,
            OnboardingStatus status, String productId, InstitutionType institutionType) {

        return buildQueryParams(taxCode, originId, institutionType)
                .onItem().transformToUni(queryParams -> {
                    if (Objects.isNull(queryParams)) return Uni.createFrom().item(List.of());
                    return findOnboardings(queryParams.taxCode(), queryParams.originId(),
                            subunitCode, origin, status, productId);
                });
    }

    /**
     * Active onboardings that prevent a new onboarding of {@code institutionType}: the same ones
     * {@link #} finds, or none when the product compatibility matrix allows it.
     * Without an institution type, or when the product is unknown, every active onboarding blocks.
     */
    public Uni<List<OnboardingResponse>> findBlockingOnboardings(
            String taxCode, String subunitCode, String origin, String originId,
            OnboardingStatus status, String productId, InstitutionType institutionType) {
        return verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType)
                .onItem().transformToUni(active -> {
                    if (active.isEmpty() || Objects.isNull(institutionType)) {
                        return Uni.createFrom().item(active);
                    }
                    return productService.getProduct(productId)
                            .onFailure(ResourceNotFoundException.class).recoverWithNull()
                            .onItem().transform(product ->
                                    isBlockedByActiveOnboardings(active, institutionType, product, taxCode)
                                            ? active
                                            : List.<OnboardingResponse>of());
                });
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    /**
     * Looks up completed onboardings for the given institution and product.
     *
     * @param institution the institution to look up
     * @param productId the product identifier
     * @return a {@link Uni} containing the matching completed onboardings
     */
    private Uni<List<OnboardingResponse>> findCompletedOnboardings(Institution institution, String productId) {
        String origin = institution.getOrigin() != null ? institution.getOrigin().getValue() : null;
        InstitutionType lookupInstitutionType = institution.getInstitutionType();
        return verifyOnboarding(institution.getTaxCode(), institution.getSubunitCode(),
                origin, institution.getOriginId(), COMPLETED, productId, lookupInstitutionType);
    }

    /**
     * Determines whether any existing onboarding blocks a candidate institution type according to
     * the product compatibility matrix.
     *
     * @param onboardings the existing onboardings
     * @param candidate the institution type being checked
     * @param product the product whose compatibility matrix applies
     * @return {@code true} when at least one existing onboarding blocks the candidate
     */
    private boolean isBlockedByActiveOnboardings(List<OnboardingResponse> onboardings,
                                                 InstitutionType candidate, ProductResponse product, String institutionTaxCode) {
      List<String> activeTypes = onboardings.stream()
        .map(r -> Optional.ofNullable(r.getInstitution()).map(InstitutionResponse::getInstitutionType).orElse(null))
        .toList();
      String candidateType = Optional.ofNullable(candidate).map(Enum::name).orElse(null);
      boolean blockedBy = InstitutionTypeCompatibility.of(product).isBlockedBy(activeTypes, candidateType);
      log.info("Compatibility matrix check, blocked : {}; " + MATRIX_LOG_CONTEXT, blockedBy, getProductId(product), institutionTaxCode, candidateType, activeTypes);
      return blockedBy;
    }

  private static String getProductId(ProductResponse product) {
    return Optional.ofNullable(product)
      .map(ProductResponse::getProductId)
      .orElse("<unknown>");
  }

  /**
     * Validates the product and ensures the referenced onboarding exists and is completed.
     *
     * @param onboarding the onboarding containing the reference and institution data
     * @param productId the product identifier to validate
     * @return a {@link Uni} containing {@code true} when the referenced onboarding is valid
     */
    private Uni<Boolean> checkIfOnboardingNotExistAndValidateAllowedProductList(
            Onboarding onboarding, String productId) {
        return validateAllowedProductList(onboarding.getInstitution().getTaxCode(),
                        onboarding.getInstitution().getSubunitCode(), productId, onboarding.getTenantId())
                .flatMap(ignored -> {
                    if (Objects.isNull(onboarding.getReferenceOnboardingId())) {
                        return Uni.createFrom().failure(new InvalidRequestException(
                                INVALID_REFERENCE_ONBORADING.getMessage(), INVALID_REFERENCE_ONBORADING.getCode()));
                    }
                    return onboardingRepository.findByIdOptional(onboarding.getReferenceOnboardingId())
                            .onItem().transformToUni(opt ->
                                    opt.map(Onboarding.class::cast)
                                            .filter(ref -> ref.getStatus().equals(COMPLETED))
                                            .map(ref -> Uni.createFrom().item(Boolean.TRUE))
                                            .orElse(Uni.createFrom().failure(new InvalidRequestException(
                                                    String.format(PRODUCT_NOT_ONBOARDED.getMessage(),
                                                            onboarding.getProductId(),
                                                            onboarding.getInstitution().getTaxCode(),
                                                            PRODUCT_NOT_ONBOARDED.getCode())))));
                });
    }

    /**
     * Loads a valid product for the tenant, then verifies that it is enabled or explicitly allows
     * the institution tax code.
     *
     * @param taxCode the institution tax code
     * @param subunitCode the institution subunit code
     * @param productId the product identifier
     * @param tenantId the tenant identifier, or {@code null} to use the default lookup
     * @return a {@link Uni} containing the allowed product, or failing when it is not allowed
     */
    private Uni<ProductResponse> validateAllowedProductList(String taxCode, String subunitCode,
                                                            String productId, String tenantId) {
        Uni<ProductResponse> productUni = Objects.isNull(tenantId)
                ? productService.getValidProduct(productId)
                : productService.getValidProduct(productId, tenantId);
        return productUni.onItem().transformToUni(product -> ensureProductAllowed(taxCode, subunitCode, product));
    }

    /**
     * Ensures a product is enabled or explicitly allows the institution tax code.
     *
     * @param taxCode the institution tax code
     * @param subunitCode the institution subunit code
     * @param product the product to validate
     * @return a {@link Uni} containing the product when allowed, or failing with an onboarding
     *         not allowed exception
     */
    private Uni<ProductResponse> ensureProductAllowed(String taxCode, String subunitCode, ProductResponse product) {
        log.info("Validating allowed map for: taxCode {}, subunitCode {}, product {}",
                taxCode, subunitCode, product.getProductId());
        return isProductEnabledOrTaxCodeAllowed(product, taxCode)
                ? Uni.createFrom().item(product)
                : Uni.createFrom().failure(new OnboardingNotAllowedException(
                        String.format(ONBOARDING_NOT_ALLOWED_ERROR_MESSAGE_TEMPLATE.getMessage(),
                                taxCode, product.getProductId()),
                        DEFAULT_ERROR.getCode()));
    }

    /**
     * Checks whether a product is enabled or includes the tax code in its allowlist.
     *
     * @param product the product configuration
     * @param taxCode the institution tax code
     * @return {@code true} when the product is enabled or the tax code is explicitly allowed
     */
    private boolean isProductEnabledOrTaxCodeAllowed(ProductResponse product, String taxCode) {
        boolean enabled = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getEnabled)
                .orElse(Boolean.FALSE);
        List<String> allowedTaxCodes = Optional.ofNullable(product)
                .map(ProductResponse::getFeatures)
                .map(Features::getAllowedInstitutionTaxCode)
                .orElse(List.of());
        return enabled || allowedTaxCodes.stream().anyMatch(current -> current.equalsIgnoreCase(taxCode));
    }

    record QueryParams(String taxCode, String originId) {}

    /**
     * Builds the identity parameters used to query onboarding records, resolving personal tax codes
     * to registry user identifiers when required.
     *
     * @param taxCode the institution or individual's tax code
     * @param originId the identifier assigned by the institution origin
     * @param institutionType the institution type
     * @return a {@link Uni} containing the resolved query parameters, or {@code null} when the
     *         personal user cannot be found
     */
    private Uni<QueryParams> buildQueryParams(String taxCode, String originId, InstitutionType institutionType) {
        if (InstitutionType.PRV_PF.equals(institutionType)) {
            return userRegistryApi.searchUsingPOST(UserRegistryHelper.USERS_FIELD_LIST,
                            new UserSearchDto().fiscalCode(taxCode))
                    .onItem().transform(u -> {
                        String userId = u.getId().toString();
                        return new QueryParams(userId, userId);
                    })
                    .onFailure().recoverWithUni(t -> {
                        if (t instanceof WebApplicationException wae && wae.getResponse().getStatus() == 404) {
                            return Uni.createFrom().nullItem();
                        }
                        return Uni.createFrom().failure(t);
                    });
        }
        return Uni.createFrom().item(new QueryParams(taxCode, originId));
    }

    /**
     * Queries and maps onboardings matching the supplied identity and filters, excluding records
     * that reference another onboarding.
     *
     * @param taxCode the resolved tax code or registry user identifier
     * @param originId the resolved origin identifier
     * @param subunitCode the institution subunit code
     * @param origin the institution origin
     * @param status the onboarding status
     * @param productId the product identifier
     * @return a {@link Uni} containing matching onboarding responses
     */
    private Uni<List<OnboardingResponse>> findOnboardings(String taxCode, String originId, String subunitCode,
                                                            String origin, OnboardingStatus status, String productId) {
        boolean hasTaxCode = StringUtils.isNotBlank(taxCode);
        Map<String, Object> params = getQueryParamsForInstitutionOnboarding(
                taxCode, originId, subunitCode, origin, status, productId, hasTaxCode);
        Document query = QueryUtils.buildQuery(params);
        return onboardingRepository.find(query).stream()
                .map(Onboarding.class::cast)
                .map(onboardingMapper::toResponse)
                .filter(r -> Objects.isNull(r.getReferenceOnboardingId()))
                .collect().asList();
    }

    /**
     * Creates the repository query filters for institution onboardings, applying central-entity
     * subunit matching when a tax code is present without a subunit code.
     *
     * @param taxCode the institution tax code
     * @param originId the identifier assigned by the institution origin
     * @param subunitCode the institution subunit code
     * @param origin the institution origin
     * @param status the onboarding status
     * @param productId the product identifier
     * @param hasTaxCode whether the institution tax code is present
     * @return the query filters used by the repository
     */
    private static Map<String, Object> getQueryParamsForInstitutionOnboarding(
            String taxCode, String originId, String subunitCode, String origin,
            OnboardingStatus status, String productId, boolean hasTaxCode) {
        Map<String, Object> params = QueryUtils.createMapForInstitutionOnboardingsQueryParameter(
                taxCode,
                subunitCode,
                hasTaxCode ? null : origin,
                hasTaxCode ? null : originId,
                status,
                productId);
        if (hasTaxCode && StringUtils.isBlank(subunitCode)) {
            params.put(
                    QueryUtils.FieldNames.INSTITUTION_SUBUNIT_CODE,
                    CENTRAL_ENTITY_SUBUNIT_CODES);
        }
        return params;
    }

    /**
     * Checks whether the onboarding is an aggregator onboarding for the PROD_IO product.
     *
     * @param onboarding the onboarding to inspect
     * @return {@code true} when the onboarding is an aggregator onboarding for PROD_IO
     */
    private boolean isAggregatorProdIo(Onboarding onboarding) {
        return Boolean.TRUE.equals(onboarding.getIsAggregator())
                && it.pagopa.selfcare.onboarding.common.ProductId.PROD_IO.getValue().equals(onboarding.getProductId());
    }

    /**
     * Creates the conflict exception raised when the product is already onboarded.
     *
     * @param product the product that conflicts with an existing onboarding
     * @param institution the institution that already has the onboarding
     * @return the corresponding resource-conflict exception
     */
    public ResourceConflictException createProductAlreadyOnboardedException(ProductResponse product, Institution institution) {
        return new ResourceConflictException(
                String.format(PRODUCT_ALREADY_ONBOARDED.getMessage(), product.getProductId(), institution.getTaxCode()),
                PRODUCT_ALREADY_ONBOARDED.getCode());
    }

    /**
     * Creates the increment-required exception for an existing product onboarding.
     *
     * @param product the product that requires an increment
     * @param institution the institution with the existing onboarding
     * @return the corresponding increment-required exception
     */
    private IncrementRequiredException createIncrementRequiredException(ProductResponse product, Institution institution) {
        return new IncrementRequiredException(
                String.format(PRODUCT_ALREADY_ONBOARDED.getMessage(), product.getProductId(), institution.getTaxCode()),
                PRODUCT_ALREADY_ONBOARDED.getCode());
    }

    /**
     * Builds an onboarding entity from an aggregate institution request.
     *
     * @param aggregate the aggregate institution request
     * @return an onboarding entity populated with the mapped institution
     */
    public Onboarding buildOnboardingFromAggregate(AggregateInstitutionRequest aggregate) {
        Onboarding onboarding = new Onboarding();
        onboarding.setInstitution(institutionMapper.toEntity(aggregate));
        return onboarding;
    }
}
