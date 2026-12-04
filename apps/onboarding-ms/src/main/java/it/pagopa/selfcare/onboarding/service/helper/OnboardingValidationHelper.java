package it.pagopa.selfcare.onboarding.service.helper;

import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED;
import static it.pagopa.selfcare.onboarding.constants.CustomError.*;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.*;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.common.ProductId;
import it.pagopa.selfcare.onboarding.controller.request.AggregateInstitutionRequest;
import it.pagopa.selfcare.onboarding.controller.request.UserRequest;
import it.pagopa.selfcare.onboarding.controller.response.InstitutionResponse;
import it.pagopa.selfcare.onboarding.controller.response.OnboardingResponse;
import it.pagopa.selfcare.onboarding.entity.Billing;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.registry.RegistryResourceFactory;
import it.pagopa.selfcare.onboarding.exception.*;
import it.pagopa.selfcare.onboarding.mapper.InstitutionMapper;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.util.InstitutionTypeCompatibility;
import it.pagopa.selfcare.onboarding.util.QueryUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.openapi.quarkus.product_json.model.Features;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.user_registry_json.api.UserApi;
import org.openapi.quarkus.user_registry_json.model.UserSearchDto;

/**
 * Helper che raccoglie tutta la logica di validazione del processo di onboarding:
 * verifica duplicati, validazione tax code, ruoli, aggregati e permissioni prodotto.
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

    // -------------------------------------------------------------------------
    // Verifica duplicati onboarding
    // -------------------------------------------------------------------------

    /**
     * Verifica se il prodotto (e il suo parent) è già stato sottoscritto dall'istituzione.
     * Nel flusso aggregates-increment, il conflitto è atteso: viene ignorato.
     */
    public Uni<Void> verifyAlreadyOnboarding(Institution institution, ProductResponse product,
                                              boolean isAggregatesIncrement) {
        return resolveParentProduct(product)
                .onItem().transformToUni(parent ->
                        verifyAlreadyOnboarding(institution, product, parent, isAggregatesIncrement));
    }

    public Uni<Void> verifyAlreadyOnboarding(Institution institution, ProductResponse product,
                                              ProductResponse parentProduct, boolean isAggregatesIncrement) {
        if (isAggregatesIncrement) {
            return verifyAlreadyOnboardingForProductAndProductParent(institution, product, parentProduct)
                    .onFailure(ResourceConflictException.class).recoverWithNull()
                    .replaceWithVoid();
        }
        return verifyAlreadyOnboardingForProductAndProductParent(institution, product, parentProduct)
                .replaceWithVoid();
    }

    /**
     * Only the parent product, when present, is read: {@code product} is the one already loaded by the caller.
     * The parent is a prerequisite, so any active onboarding on it satisfies the check regardless of the
     * institution type; the compatibility matrix applies to the product itself.
     */
    public Uni<Boolean> verifyAlreadyOnboardingForProductAndProductParent(
            Institution institution, ProductResponse product) {
        return resolveParentProduct(product)
                .onItem().transformToUni(parent ->
                        verifyAlreadyOnboardingForProductAndProductParent(institution, product, parent));
    }

    public Uni<ProductResponse> resolveParentProduct(ProductResponse product) {
        String productParentId = product.getParentId();
        return Optional.ofNullable(productParentId)
                .map(id -> productService.getValidProduct(id))
                .orElse(Uni.createFrom().nullItem());
    }

    public Uni<Boolean> verifyAlreadyOnboardingForProductAndProductParent(
            Institution institution, ProductResponse product, ProductResponse parentProduct) {
        String productParentId = product.getParentId();
        if (Optional.ofNullable(productParentId).isPresent()) {
            Optional<ProductResponse> resolvedParentProduct = Optional.ofNullable(parentProduct);
            if (resolvedParentProduct.isEmpty()) {
                return Uni.createFrom().failure(new IllegalStateException(
                        "Parent product " + productParentId + " must be resolved before onboarding validation"));
            }
            log.info("Verifying already onboarding for institution: {}, productId: {}, parentId: {}",
                    institution.getDescription(), product.getProductId(), productParentId);
            return verifyParentOnboardedAndProductNotOnboarded(
                    institution, product, resolvedParentProduct.get());
        } else {
            log.info("Verifying already onboarding for institution: {}, productId: {}",
                    institution.getDescription(), product.getProductId());
            return checkIfAlreadyOnboardingAndValidateAllowedProductList(
                    institution, product, institution.getInstitutionType());
        }
    }

  private Uni<Boolean> verifyParentOnboardedAndProductNotOnboarded(
    Institution institution, ProductResponse product, ProductResponse parentProduct) {
    return checkIfAlreadyOnboardingAndValidateAllowedProductList(institution, parentProduct, null)
      .onItem().transformToUni(result -> getParentNotOnboardedFailure(institution, parentProduct))
      .onFailure(ResourceConflictException.class)
      .recoverWithUni(ignored -> checkIfAlreadyOnboardingAndValidateAllowedProductList(
        institution, product, institution.getInstitutionType())
      );
    }

  private static Uni<Boolean> getParentNotOnboardedFailure(Institution institution, ProductResponse parentProduct) {
    return Uni.createFrom().<Boolean>failure(
      new InvalidRequestException(
        String.format(PARENT_PRODUCT_NOT_ONBOARDED.getMessage(),
        parentProduct.getProductId(), institution.getTaxCode()),
        PARENT_PRODUCT_NOT_ONBOARDED.getCode()));
  }

  public Uni<Boolean> verifyOnboardingNotExistForProductAndProductParent(
            Onboarding onboarding, String productId, String productParentId) {
        return Objects.nonNull(productParentId)
                ? checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productParentId)
                        .onFailure(ResourceConflictException.class)
                        .recoverWithUni(ignore -> checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productId))
                : checkIfOnboardingNotExistAndValidateAllowedProductList(onboarding, productId);
    }

    /** Gestisce il caso di conflitto nel flusso di import aggregator. */
    public Uni<ProductResponse> handleConflictForImport(Onboarding onboarding, ProductResponse product) {
        log.info("Handling conflict for import: institutionTaxCode: {}, productId: {}, isAggregator: {}",
                onboarding.getInstitution().getTaxCode(), product.getProductId(), onboarding.getIsAggregator());
        if (!isAggregatorProdIo(onboarding)) {
            return Uni.createFrom().failure(createConflictException(product, onboarding.getInstitution()));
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

    private String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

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
     * Valida il tax code rispetto alle regole del prodotto:
     * se è un CF persona fisica richiede {@code allowIndividualOnboarding},
     * altrimenti {@code allowCompanyOnboarding}.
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
     * Valida gli aggregati verificando che i dati presenti nel registry proxy
     * corrispondano a quelli della richiesta.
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
     * {@link #verifyOnboarding} finds, or none when the product compatibility matrix allows it.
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
                                    isBlockedByActiveOnboardings(active, institutionType, product)
                                            ? active
                                            : List.<OnboardingResponse>of());
                });
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Uni<Boolean> checkIfAlreadyOnboardingAndValidateAllowedProductList(
            Institution institution, ProductResponse product, InstitutionType candidateType) {
        String productId = product.getProductId();
        return ensureProductAllowed(institution.getTaxCode(), institution.getSubunitCode(), product)
                .flatMap(allowed -> {
                    String origin = institution.getOrigin() != null ? institution.getOrigin().getValue() : null;
                    return verifyOnboarding(institution.getTaxCode(), institution.getSubunitCode(),
                                    origin, institution.getOriginId(), COMPLETED, productId, institution.getInstitutionType())
                            .flatMap(responses -> handleOnboardingResponses(
                                    responses, productId, institution, allowed, candidateType));
                });
    }

    private Uni<Boolean> handleOnboardingResponses(List<OnboardingResponse> responses, String productId,
                                                    Institution institution, ProductResponse product,
                                                    InstitutionType candidateType) {
        if (responses.isEmpty()) return Uni.createFrom().item(Boolean.TRUE);
        if (isProductIoWithoutReferenceOnboarding(productId, responses)) return Uni.createFrom().item(Boolean.TRUE);
        if (!isBlockedByActiveOnboardings(responses, candidateType, product)) {
            return Uni.createFrom().item(Boolean.TRUE);
        }
        return Uni.createFrom().failure(new ResourceConflictException(
                String.format(PRODUCT_ALREADY_ONBOARDED.getMessage(), productId, institution.getTaxCode()),
                PRODUCT_ALREADY_ONBOARDED.getCode()));
    }

    private boolean isBlockedByActiveOnboardings(List<OnboardingResponse> active,
                                                  InstitutionType candidate, ProductResponse product) {
        List<String> activeTypes = active.stream()
                .map(r -> Optional.ofNullable(r.getInstitution()).map(InstitutionResponse::getInstitutionType).orElse(null))
                .toList();
        String candidateType = Optional.ofNullable(candidate).map(Enum::name).orElse(null);
        return InstitutionTypeCompatibility.of(product).isBlockedBy(activeTypes, candidateType);
    }

    private boolean isProductIoWithoutReferenceOnboarding(String productId, List<OnboardingResponse> responses) {
        return ProductId.PROD_IO.getValue().equals(productId)
                && responses.stream().allMatch(r -> Objects.nonNull(r.getReferenceOnboardingId()));
    }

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

    private Uni<ProductResponse> validateAllowedProductList(String taxCode, String subunitCode,
                                                            String productId, String tenantId) {
        Uni<ProductResponse> productUni = Objects.isNull(tenantId)
                ? productService.getValidProduct(productId)
                : productService.getValidProduct(productId, tenantId);
        return productUni.onItem().transformToUni(product -> ensureProductAllowed(taxCode, subunitCode, product));
    }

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

    private boolean isAggregatorProdIo(Onboarding onboarding) {
        return Boolean.TRUE.equals(onboarding.getIsAggregator())
                && it.pagopa.selfcare.onboarding.common.ProductId.PROD_IO.getValue().equals(onboarding.getProductId());
    }

    public ResourceConflictException createConflictException(ProductResponse product, Institution institution) {
        return new ResourceConflictException(
                String.format(PRODUCT_ALREADY_ONBOARDED.getMessage(), product.getProductId(), institution.getTaxCode()),
                PRODUCT_ALREADY_ONBOARDED.getCode());
    }

    private IncrementRequiredException createIncrementRequiredException(ProductResponse product, Institution institution) {
        return new IncrementRequiredException(
                String.format(PRODUCT_ALREADY_ONBOARDED.getMessage(), product.getProductId(), institution.getTaxCode()),
                PRODUCT_ALREADY_ONBOARDED.getCode());
    }

    public Onboarding buildOnboardingFromAggregate(AggregateInstitutionRequest aggregate) {
        Onboarding onboarding = new Onboarding();
        onboarding.setInstitution(institutionMapper.toEntity(aggregate));
        return onboarding;
    }
}
