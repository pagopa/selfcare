package it.pagopa.selfcare.onboarding.service.helper;

import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED;
import static it.pagopa.selfcare.onboarding.common.WorkflowType.CONTRACT_UPDATE;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.controller.request.AggregateInstitutionRequest;
import it.pagopa.selfcare.onboarding.controller.request.UserRequest;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.InstitutionMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.OrchestrationService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.service.util.ProductConfigUtils;
import it.pagopa.selfcare.onboarding.util.QueryUtils;
import it.pagopa.selfcare.onboarding.util.SortEnum;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.*;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.openapi.quarkus.core_json.api.InstitutionApi;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.RoleMapping;

/**
 * Helper che gestisce la persistenza degli onboarding e
 * l'avvio dell'orchestrazione associata.
 */
@Slf4j
@ApplicationScoped
public class OnboardingPersistenceHelper {

    @Inject
    UserRegistryHelper userRegistryHelper;

    @Inject
    OnboardingValidationHelper validationHelper;

    @Inject
    OrchestrationService orchestrationService;

    @Inject
    OnboardingRepository onboardingRepository;
    @Inject
    ProductService productService;

    @Inject
    InstitutionMapper institutionMapper;

    @RestClient
    @Inject
    InstitutionApi institutionApi;

    // -------------------------------------------------------------------------
    // Persistenza onboarding
    // -------------------------------------------------------------------------

    /**
     * Persiste l'onboarding, recupera le risorse utente e
     * (se presente un parentId) risolve l'institutionId dal prodotto padre.
     */
    public Uni<Onboarding> persistOnboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                               ProductResponse product, List<AggregateInstitutionRequest> aggregates) {
        return persistOnboarding(onboarding, userRequests, product, aggregates, null);
    }

    public Uni<Onboarding> persistOnboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                               ProductResponse product, List<AggregateInstitutionRequest> aggregates,
                                               ProductResponse parentProduct) {
        log.info("Persist onboarding for: product {}, product parent {}", product.getProductId(), product.getParentId());

        return resolveRoleMappings(product, onboarding, parentProduct)
                .onItem().transformToUni(roleMappings -> {
                    Uni<Onboarding> withInstitutionId = Objects.nonNull(product.getParentId())
                            ? setInstitutionId(onboarding, product.getParentId())
                            : Uni.createFrom().item(onboarding);
                    return withInstitutionId.onItem().transformToUni(o ->
                            storeAndValidateOnboarding(o, userRequests, product, aggregates, roleMappings));
                });
    }

    /**
     * Persiste (upsert) l'onboarding senza alcun side-effect di orchestrazione.
     * Da usare quando il chiamante vuole controllare esplicitamente il trigger.
     */
    public Uni<Onboarding> updateOnboarding(Onboarding onboarding) {
        log.info("Persist onboarding: taxCode {}, subunitCode {}, type {}",
          onboarding.getInstitution().getTaxCode(),
          onboarding.getInstitution().getSubunitCode(),
          onboarding.getInstitution().getInstitutionType());
        return onboardingRepository.persistOrUpdate(onboarding);
    }

    /**
     * Recupera gli onboarding completati filtrati per i parametri forniti,
     * ordinati per data di creazione discendente.
     */
    public Multi<Onboarding> getOnboardingByFilters(String taxCode, String subunitCode,
                                                      String origin, String originId, String productId) {
        Map<String, Object> params = QueryUtils.createMapForInstitutionOnboardingsQueryParameter(
                taxCode, subunitCode, origin, originId, COMPLETED, productId);
        Document sort = QueryUtils.buildSortDocument(Onboarding.Fields.createdAt.name(), SortEnum.DESC);
        Document query = QueryUtils.buildQuery(params);
        return onboardingRepository.find(query, sort).stream();
    }

    /**
     * Cerca l'onboarding precedente completato e imposta su quello corrente
     * il referenceOnboardingId, il billing e il previousManagerId.
     */
    public Uni<Onboarding> addReferencedOnboardingId(Onboarding onboarding) {
        return addReferencedOnboardingId(onboarding, false);
    }

    /**
     * Come {@link #addReferencedOnboardingId(Onboarding)}, ma se {@code inheritReferencedInstitution}
     * è {@code true} eredita anche l'istituzione dall'onboarding referenziato (mantenendo
     * l'institutionType eventualmente specificato nella richiesta corrente). Utile per i flussi in
     * cui l'istituzione non viene fornita a partire da un servizio esterno ma è già presente
     * sull'onboarding precedente.
     */
    public Uni<Onboarding> addReferencedOnboardingId(Onboarding onboarding, boolean inheritReferencedInstitution) {
        final String taxCode = onboarding.getInstitution().getTaxCode();
        final String origin = onboarding.getInstitution().getOrigin().name();
        final String originId = onboarding.getInstitution().getOriginId();
        final String productId = onboarding.getProductId();
        final String subunitCode = onboarding.getInstitution().getSubunitCode();

        return userRegistryHelper.resolveTaxCodeForQuery(taxCode)
                .onItem().transformToUni(resolvedTaxCode -> {
                    if (Objects.isNull(resolvedTaxCode) && UserRegistryHelper.isPersonalFiscalCode(taxCode)) {
                        return Uni.createFrom().failure(new ResourceNotFoundException(
                                String.format("User not found on PDV for taxCode %s", taxCode)));
                    }
                    String resolvedOriginId = UserRegistryHelper.isPersonalFiscalCode(taxCode) ? resolvedTaxCode : originId;
                    return doAddReferencedOnboardingId(onboarding, resolvedTaxCode, subunitCode, origin,
                            resolvedOriginId, productId, inheritReferencedInstitution);
                });
    }

    private Uni<Onboarding> doAddReferencedOnboardingId(Onboarding onboarding, String taxCode,
                                                         String subunitCode, String origin,
                                                         String originId, String productId,
                                                         boolean inheritReferencedInstitution) {
        Multi<Onboarding> onboardings = getOnboardingByFilters(taxCode, subunitCode, origin, originId, productId);

        Uni<Onboarding> current = onboardings
                .filter(item -> Objects.isNull(item.getReferenceOnboardingId()))
                .toUni().onItem().ifNull()
                .failWith(() -> new ResourceNotFoundException(
                        String.format("Onboarding for taxCode %s, origin %s, originId %s, productId %s, subunitCode %s not found",
                                taxCode, origin, originId, productId, subunitCode)))
                .call(prev -> CONTRACT_UPDATE.equals(onboarding.getWorkflowType())
                        && !Boolean.TRUE.equals(prev.getContractUpdateRequired())
                        ? Uni.createFrom().failure(new InvalidRequestException(String.format(
                                "Contract update not required for onboarding %s", prev.getId())))
                        : Uni.createFrom().voidItem())
                .call(prev -> {
                    onboarding.setReferenceOnboardingId(prev.getId());
                    onboarding.setBilling(prev.getBilling());
                    if (CONTRACT_UPDATE.equals(onboarding.getWorkflowType())) {
                        onboarding.setPricingPlan(prev.getPricingPlan());
                        onboarding.setAdditionalInformations(prev.getAdditionalInformations());
                    }
                    if (inheritReferencedInstitution) {
                        inheritInstitutionFromReferenced(onboarding, prev);
                        return refreshInstitution(onboarding);
                    }
                    return Uni.createFrom().voidItem();
                });

        return current
                .onItem().transformToUni(ignored -> onboardings.collect().first())
                .onItem().invoke(last -> {
                    String prevManagerId = last.getUsers().stream()
                            .filter(u -> u.getRole().equals(PartyRole.MANAGER))
                            .map(User::getId).findFirst().orElse(null);
                    if (!CONTRACT_UPDATE.equals(onboarding.getWorkflowType())) {
                        onboarding.setPreviousManagerId(prevManagerId);
                    }
                })
                .replaceWith(onboarding);
    }

    /**
     * Copia sull'onboarding corrente l'istituzione dell'onboarding referenziato, preservando
     * l'institutionType eventualmente valorizzato sulla richiesta corrente.
     */
    private static void inheritInstitutionFromReferenced(Onboarding onboarding, Onboarding referenced) {
        Institution referencedInstitution = referenced.getInstitution();
        if (Objects.isNull(referencedInstitution)) {
            return;
        }
        Institution requestedInstitution = onboarding.getInstitution();
        if (Objects.nonNull(requestedInstitution) && Objects.nonNull(requestedInstitution.getInstitutionType())) {
            referencedInstitution.setInstitutionType(requestedInstitution.getInstitutionType());
        }
        onboarding.setInstitution(referencedInstitution);
    }

    /**
     * Refreshes the PEC and the institution's current data.
     * Missing current values or a failed request leave the inherited data unchanged.
     */
    private Uni<Void> refreshInstitution(Onboarding onboarding) {
        Institution institution = onboarding.getInstitution();
        if (Objects.isNull(institution) || Objects.isNull(institution.getId())) {
            return Uni.createFrom().voidItem();
        }
        return Uni.createFrom().deferred(() -> institutionApi.retrieveInstitutionByIdUsingGET(institution.getId(), null))
                .onItem().invoke(response -> {
                    if (Objects.nonNull(response)) {
                        Institution current = institutionMapper.toEntity(response);
                        updateIfNotBlank(current.getDescription(), institution::setDescription);
                        updateIfNotBlank(current.getAddress(), institution::setAddress);
                        updateIfNotBlank(current.getZipCode(), institution::setZipCode);
                        updateIfNotBlank(current.getCity(), institution::setCity);
                        updateIfNotBlank(current.getCounty(), institution::setCounty);
                        updateIfNotBlank(current.getCountry(), institution::setCountry);
                        updateIfNotBlank(current.getIstatCode(), institution::setIstatCode);
                        updateIfNotBlank(current.getLegalForm(), institution::setLegalForm);
                        updateIfNotBlank(current.getRea(), institution::setRea);
                        updateIfNotBlank(current.getShareCapital(), institution::setShareCapital);
                        updateIfNotBlank(current.getBusinessRegisterPlace(), institution::setBusinessRegisterPlace);
                        updateIfNotBlank(current.getSupportEmail(), institution::setSupportEmail);
                        updateIfNotBlank(current.getSupportPhone(), institution::setSupportPhone);
                        updateIfNotBlank(current.getParentDescription(), institution::setParentDescription);
                        if (Objects.nonNull(current.getGeographicTaxonomies())
                                && !current.getGeographicTaxonomies().isEmpty()) {
                            institution.setGeographicTaxonomies(current.getGeographicTaxonomies());
                        }
                        updateIfNotBlank(response.getDigitalAddress(), institution::setDigitalAddress);
                    }
                })
                .onFailure().recoverWithItem(throwable -> {
                    log.warn("Unable to refresh institution data for institution {}: {}",
                            institution.getId(), throwable.getMessage());
                    return null;
                })
                .replaceWithVoid();
    }

    private static void updateIfNotBlank(String value, Consumer<String> setter) {
        if (Objects.nonNull(value) && !value.isBlank()) {
            setter.accept(value);
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Uni<Onboarding> storeAndValidateOnboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                                          ProductResponse product, List<AggregateInstitutionRequest> aggregates,
                                                          Map<PartyRole, RoleMapping> roleMappings) {
        List<PartyRole> allowedRoles = ProductConfigUtils.validRoles(product,
                onboarding.getInstitution().getInstitutionType());
        return validationHelper.validationRole(userRequests, allowedRoles)
                .onItem().transformToUni(ignore ->
                        validationHelper.validateUserAggregatesRoles(aggregates, allowedRoles))
                .onItem().transformToUni(ignore ->
                        retrieveAndSetUserAggregatesResources(onboarding, aggregates, roleMappings))
                .onItem().transformToUni(ignore ->
                        userRegistryHelper.retrieveUserResources(userRequests, roleMappings))
                .onItem().invoke(onboarding::setUsers)
                .onItem().transformToUni(ignore -> onboardingRepository.persist(onboarding));
    }

    private Uni<Void> retrieveAndSetUserAggregatesResources(Onboarding onboarding,
                                                              List<AggregateInstitutionRequest> aggregates,
                                                              Map<PartyRole, RoleMapping> roleMappings) {
        if (Objects.isNull(aggregates) || aggregates.isEmpty()) return Uni.createFrom().voidItem();

        return Multi.createFrom().iterable(aggregates)
                .filter(a -> Objects.nonNull(a.getUsers()) && !a.getUsers().isEmpty())
                .onItem().invoke(a -> log.debug("Retrieving user resources for aggregate: {}", a.getTaxCode()))
                .onItem().transformToUni(a ->
                        userRegistryHelper.retrieveUserResources(a.getUsers(), roleMappings)
                                .onFailure().invoke(t -> log.error("Error retrieving user resources for aggregate: {}", a.getTaxCode(), t))
                                .onItem().invoke(users -> setUsersInAggregate(onboarding, a, users)))
                .concatenate().onItem().ignoreAsUni();
    }

    private static void setUsersInAggregate(Onboarding onboarding, AggregateInstitutionRequest aggregate,
                                             List<User> users) {
        onboarding.getAggregates().stream()
                .filter(ai -> Optional.ofNullable(ai.getSubunitCode()).equals(Optional.ofNullable(aggregate.getSubunitCode()))
                        && ai.getTaxCode().equals(aggregate.getTaxCode()))
                .findAny()
                .ifPresent(ai -> ai.setUsers(users));
    }

    private Uni<Onboarding> setInstitutionId(Onboarding onboarding, String parentId) {
        final String taxCode = onboarding.getInstitution().getTaxCode();
        final String origin = onboarding.getInstitution().getOrigin().name();
        final String originId = onboarding.getInstitution().getOriginId();
        final String subunitCode = onboarding.getInstitution().getSubunitCode();
        final String institutionType = onboarding.getInstitution().getInstitutionType().name();

        return getOnboardingByFilters(taxCode, subunitCode, origin, originId, parentId)
                .filter(item -> institutionType.equalsIgnoreCase(item.getInstitution().getInstitutionType().name()))
                .collect().asList()
                .onItem().transformToUni(list -> {
                    if (!list.isEmpty()) {
                        onboarding.getInstitution().setId(list.get(0).getInstitution().getId());
                    } else {
                        throw new ResourceNotFoundException(
                                String.format("Onboarding for taxCode %s, origin %s, originId %s, parentId %s, subunitCode %s not found and institutionType %s",
                                        taxCode, origin, originId, parentId, subunitCode, institutionType));
                    }
                    return Uni.createFrom().item(onboarding);
                });
    }

    private Uni<Map<PartyRole, RoleMapping>> resolveRoleMappings(ProductResponse product, Onboarding onboarding,
                                                                   ProductResponse parentProduct) {
        if (Objects.nonNull(product.getParentId())) {
            Uni<ProductResponse> resolvedParent = Objects.nonNull(parentProduct)
                    ? Uni.createFrom().item(parentProduct)
                    : productService.getValidProduct(product.getParentId(), onboarding.getTenantId());
            return resolvedParent
                    .onItem().transform(parent -> ProductConfigUtils.roleMappings(parent,
                            onboarding.getInstitution().getInstitutionType()));
        }
        return Uni.createFrom().item(ProductConfigUtils.roleMappings(product,
                onboarding.getInstitution().getInstitutionType()));
    }

}
