package it.pagopa.selfcare.onboarding.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.pagopa.selfcare.onboarding.common.*;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.dto.OnboardingAggregateOrchestratorInput;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflow;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.InstitutionMapper;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.mapper.ProductMapper;
import it.pagopa.selfcare.onboarding.mapper.UserMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.NotificationService;
import it.pagopa.selfcare.onboarding.service.OnboardingRepositoryService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.utils.ProductConfigUtils;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.bson.Document;
import it.pagopa.selfcare.onboarding.config.TenantBehaviourSettings;
import it.pagopa.selfcare.onboarding.config.TenantMailSettings;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.openapi.quarkus.core_json.api.DelegationApi;
import org.openapi.quarkus.core_json.api.InstitutionApi;
import org.openapi.quarkus.core_json.model.*;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.RoleMapping;
import org.openapi.quarkus.party_registry_proxy_json.api.AooApi;
import org.openapi.quarkus.party_registry_proxy_json.api.InfocamereApi;
import org.openapi.quarkus.party_registry_proxy_json.api.NationalRegistriesApi;
import org.openapi.quarkus.party_registry_proxy_json.api.UoApi;
import org.openapi.quarkus.user_json.model.AddUserRoleDto;
import org.openapi.quarkus.user_json.model.ProductUser;
import org.openapi.quarkus.user_json.model.UpdateProductUsersDto;
import org.openapi.quarkus.user_registry_json.api.UserApi;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.REJECTED;
import static it.pagopa.selfcare.onboarding.common.PartyRole.MANAGER;
import static it.pagopa.selfcare.onboarding.common.ProductId.PROD_CED;
import static it.pagopa.selfcare.onboarding.common.ProductId.PROD_PN;
import static it.pagopa.selfcare.onboarding.common.ProductId.PROD_RTP;
import static it.pagopa.selfcare.onboarding.common.WorkflowType.*;
import static jakarta.ws.rs.core.Response.Status.Family.SUCCESSFUL;
import static org.openapi.quarkus.core_json.model.DelegationResponse.StatusEnum.ACTIVE;

@Slf4j
@ApplicationScoped
@SuppressWarnings({"java:S6813", "java:S107"})
public class CompletionServiceImpl implements CompletionService {

    private static final String SKIP_PERSIST_ON_EXISTING_RTP_ONBOARDING =
            "onboarding-functions.skip-persist-on-existing-rtp-onboarding";

    private static final String USERS_FIELD_LIST = "fiscalCode,familyName,name";
  private static final String STATUS = "status";
  private static final String UPDATED_AT = "updatedAt";
  private final InstitutionMapper institutionMapper;
    private final OnboardingRepository onboardingRepository;
    private final ObjectMapper objectMapper;
    private final UserMapper userMapper;
    private final ProductMapper productMapper;
    private final NotificationService notificationService;
    private final ProductService productService;
    private final OnboardingMapper onboardingMapper;
    private final OnboardingService onboardingService;
    private final TenantMailSettings mailSettings;
    private final TenantBehaviourSettings behaviourSettings;
    @ConfigProperty(name = SKIP_PERSIST_ON_EXISTING_RTP_ONBOARDING, defaultValue = "false")
    boolean skipPersistOnExistingRtpOnboarding;
    @RestClient
    @Inject
    InstitutionApi institutionApi;
    @RestClient
    @Inject
    org.openapi.quarkus.user_json.api.UserApi userApi;
    @RestClient
    @Inject
    UserApi userRegistryApi;
    @RestClient
    @Inject
    AooApi aooApi;
    @RestClient
    @Inject
    UoApi uoApi;
    @RestClient
    @Inject
    DelegationApi delegationApi;
    @RestClient
    @Inject
    org.openapi.quarkus.party_registry_proxy_json.api.InstitutionApi institutionRegistryProxyApi;
    @RestClient
    @Inject
    org.openapi.quarkus.user_json.api.InstitutionApi userInstitutionApi;
    @RestClient
    @Inject
    InfocamereApi infocamereApi;
    @RestClient
    @Inject
    NationalRegistriesApi nationalRegistriesApi;
    @Inject
    DocumentService documentService;
    @Inject
    OnboardingRepositoryService onboardingRepositoryService;

    public CompletionServiceImpl(ProductService productService,
                                 NotificationService notificationService,
                                 OnboardingMapper onboardingMapper,
                                 UserMapper userMapper,
                                 ProductMapper productMapper,
                                 InstitutionMapper institutionMapper,
                                 OnboardingRepository onboardingRepository, ObjectMapper objectMapper, OnboardingService onboardingService,
                                 TenantMailSettings mailSettings,
                                 TenantBehaviourSettings behaviourSettings) {
        this.institutionMapper = institutionMapper;
        this.onboardingRepository = onboardingRepository;
        this.objectMapper = objectMapper;
        this.productService = productService;
        this.notificationService = notificationService;
        this.onboardingMapper = onboardingMapper;
        this.userMapper = userMapper;
        this.productMapper = productMapper;
        this.onboardingService = onboardingService;
        this.mailSettings = mailSettings;
        this.behaviourSettings = behaviourSettings;
    }

    private static DelegationRequest getDelegationRequest(Onboarding onboarding) {
        DelegationRequest delegationRequest = new DelegationRequest();
        delegationRequest.setProductId(onboarding.getProductId());
        delegationRequest.setType(DelegationRequest.TypeEnum.EA);
        delegationRequest.setInstitutionFromName(onboarding.getInstitution().getDescription());
        delegationRequest.setFrom(onboarding.getInstitution().getId());
        delegationRequest.setTo(onboarding.getAggregator().getId());
        delegationRequest.setInstitutionToName(onboarding.getAggregator().getDescription());
        delegationRequest.setInstitutionFromRootName(onboarding.getInstitution().getParentDescription());
        return delegationRequest;
    }

    @Override
    public String createInstitutionAndPersistInstitutionId(Onboarding onboarding) {

        if (Objects.nonNull(onboarding.getInstitution()) &&
                StringUtils.isNotBlank(onboarding.getInstitution().getId())) {
            return onboarding.getInstitution().getId();
        }

        InstitutionResponse institutionResponse = createOrRetrieveInstitution(onboarding);

        if (Objects.nonNull(institutionResponse)) {
            onboardingRepository
                    .update("institution.id = ?1 and updatedAt = ?2 ", institutionResponse.getId(), LocalDateTime.now())
                    .where("_id", onboarding.getId());
            return institutionResponse.getId();
        }

        throw new GenericOnboardingException("Error when create institutions!");
    }

    public InstitutionResponse createOrRetrieveInstitution(Onboarding onboarding) {
        if (behaviourSettings.current().forceInstitutionPersist()) {
            //When onboarding a pg institution this condition ensures that the institution's information are persisted correctly
            return createInstitution(onboarding.getInstitution());
        }

        Institution institution = onboarding.getInstitution();
        InstitutionsResponse institutionsResponse = getInstitutions(institution);

        if (Objects.nonNull(institutionsResponse.getInstitutions())
                && institutionsResponse.getInstitutions().size() > 1) {
            throw new GenericOnboardingException("List of institutions is ambiguous, it is empty or has more than one element!!");
        }

        if (Objects.isNull(institutionsResponse.getInstitutions()) || institutionsResponse.getInstitutions().isEmpty()) {
            return createInstitution(institution);
        }

        InstitutionResponse existingInstitution = institutionsResponse.getInstitutions().get(0);

        if (shouldUpdateInstitutionFields(institution)) {
            updateInstitutionFields(existingInstitution.getId(), institution);
        }

        return existingInstitution;
    }

    private boolean shouldUpdateInstitutionFields(Institution institution) {
        return StringUtils.isNotBlank(institution.getRea())
                || StringUtils.isNotBlank(institution.getBusinessRegisterPlace())
                || StringUtils.isNotBlank(institution.getShareCapital())
                || StringUtils.isNotBlank(institution.getSupportEmail());

    }

    private void updateInstitutionFields(String institutionId, Institution institution) {
        InstitutionPut updateRequest = new InstitutionPut();
        updateRequest.setRea(institution.getRea());
        updateRequest.setBusinessRegisterPlace(institution.getBusinessRegisterPlace());
        updateRequest.setShareCapital(institution.getShareCapital());
        updateRequest.setSupportEmail(institution.getSupportEmail());

        institutionApi.updateInstitutionUsingPUT(institutionId, updateRequest);
    }

    @Override
    public void sendCompletedEmail(OnboardingWorkflow onboardingWorkflow) {
        Onboarding onboarding = onboardingWorkflow.getOnboarding();
        if (StringUtils.isBlank(onboarding.getInstitution().getDigitalAddress())) {
            log.warn("Digital address is blank for onboarding {}, skipping completed email notification", onboarding.getId());
            return;
        }
        List<String> destinationMails = CONTRACT_UPDATE.equals(onboarding.getWorkflowType())
                ? new ArrayList<>()
                : getDestinationMails(onboarding);
        destinationMails.add(onboarding.getInstitution().getDigitalAddress());
        ProductResponse product = productService.getValidProduct(onboarding.getProductId());
        notificationService.sendCompletedEmail(destinationMails, product, onboardingWorkflow);
    }

    @Override
    public void sendDeletedEmail(String onboardingId) {
        Optional<Onboarding> onboardingOpt = onboardingService.getOnboarding(onboardingId);
        if (onboardingOpt.isEmpty()) {
            log.warn("Onboarding {} not found, skipping deleted email notification", onboardingId);
            return;
        }
        Onboarding onboarding = onboardingOpt.get();
        if (StringUtils.isBlank(onboarding.getInstitution().getDigitalAddress())) {
            log.warn("Digital address is blank for onboarding {}, skipping deleted email notification", onboardingId);
            return;
        }
        // TODO only for CED RN, asap for all delete action
        if (PROD_CED.getValue().equalsIgnoreCase(onboarding.getProductId())) {
            List<String> destinationMails = getDestinationMails(onboarding);
            destinationMails.add(onboarding.getInstitution().getDigitalAddress());
            // the activity only receives the onboarding id: product-ms and the mail template storage are tenant-bound
            try (TenantContext.Scope ignored = TenantContext.open(onboarding.getTenantId())) {
                ProductResponse product = productService.getValidProduct(onboarding.getProductId());
                notificationService.sendDeletedEmail(destinationMails, product, onboarding);
            }
        }
    }

    @Override
    public void persistUsers(Onboarding onboarding) {
        // TEMPORARY SELC-9932: same condition as the SELC-9929 persistOnboarding skip; remove with it.
        if (isConflictingRtpOnboardingToSkip(onboarding)) {
            log.warn(
                    "TEMPORARY SELC-9932: skipping user creation for prod-rtp onboarding {} "
                            + "because this institution already has a completed onboarding with a different type",
                    onboarding.getId());
            return;
        }
        ProductResponse product = productService.getProduct(onboarding.getProductId());
        if (Boolean.TRUE.equals(onboarding.getIsAggregator()) && !PROD_PN.getValue().equals(onboarding.getProductId()) && verifyAllowedOnboardingByWorkflowType(onboarding.getWorkflowType())) {
            onboarding.setToAddOnAggregates(Boolean.TRUE);
        }
        for (User user : onboarding.getUsers()) {

            RoleMapping roleMapping = ProductConfigUtils.roleMappings(
                    product, onboarding.getInstitution().getInstitutionType().name()).get(user.getRole());
            if (!Boolean.TRUE.equals(roleMapping != null ? roleMapping.getSkipUserCreation() : null)) {

                AddUserRoleDto userRoleDto = userMapper.toUserRole(onboarding);
                userRoleDto.hasToSendEmail(mailSettings.current().persistUsersSendMail());
                userRoleDto.setUserMailUuid(user.getUserMailUuid());
                userRoleDto.setProduct(productMapper.toProduct(onboarding, user));
                userRoleDto.getProduct().setTokenId(onboarding.getId());
                userRoleDto.getProduct().setToAddOnAggregates(Optional.ofNullable(onboarding.getToAddOnAggregates()).orElse(false));
                try (Response response = userApi.createUserByUserId(user.getId(), userRoleDto)) {
                    if (!SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
                        throw new GenericOnboardingException("Impossible to create or update role for user with ID: " + user.getId());
                    }
                }
            }
        }
    }

    boolean verifyAllowedOnboardingByWorkflowType(WorkflowType workflowType) {
        EnumSet<WorkflowType> allowedWorkflowType = EnumSet.of(
                IMPORT_AGGREGATION,
                INCREMENT_REGISTRATION_AGGREGATOR,
                CONFIRMATION_AGGREGATOR,
                CONTRACT_REGISTRATION_AGGREGATOR
        );
        return allowedWorkflowType.contains(workflowType);
    }

    @Override
    public String createDelegation(Onboarding onboarding) {
        if (Objects.nonNull(onboarding.getAggregator())) {
            DelegationRequest delegationRequest = getDelegationRequest(onboarding);
            try {
                return delegationApi.createDelegationUsingPOST(delegationRequest).getId();
            } catch (WebApplicationException e) {
                if (e.getResponse().getStatus() != Response.Status.CONFLICT.getStatusCode()) {
                    throw e;
                }
                // a previous attempt may have created it before its result was saved
                return findActiveDelegation(delegationRequest).orElseThrow(() -> e);
            }
        } else {
            throw new GenericOnboardingException("Aggregator is null, impossible to create delegation");
        }
    }

    private Optional<String> findActiveDelegation(DelegationRequest request) {
        DelegationWithPaginationResponse response = delegationApi.getDelegationsUsingGET1(
                request.getFrom(), request.getTo(), request.getProductId(), null, null, null, null, null);
        return Optional.ofNullable(response)
                .map(DelegationWithPaginationResponse::getDelegations)
                .stream()
                .flatMap(List::stream)
                .filter(delegation -> ACTIVE.equals(delegation.getStatus())
                        && DelegationResponse.TypeEnum.EA.equals(delegation.getType())
                        && request.getFrom().equals(delegation.getInstitutionId())
                        && request.getTo().equals(delegation.getBrokerId())
                        && request.getProductId().equals(delegation.getProductId()))
                .map(DelegationResponse::getId)
                .findFirst();
    }

    @Override
    public void sendMailRejection(Onboarding onboarding) {
        List<String> destinationMails = Collections.singletonList(onboarding.getInstitution().getDigitalAddress());
        ProductResponse product = productService.getValidProduct(onboarding.getProductId());
        notificationService.sendMailRejection(destinationMails, product, onboarding);
    }

    @Override
    public void persistOnboarding(Onboarding onboarding) {
        // TEMPORARY SELC-9929: remove when institution-ms supports multiple institution types per product.
        if (isConflictingRtpOnboardingToSkip(onboarding)) {
            log.warn(
                    "TEMPORARY SELC-9929: skipping institution-ms persistence for prod-rtp onboarding {} "
                            + "because this institution already has a completed onboarding with a different type",
                    onboarding.getId());
            return;
        }

        //Prepare data for request
        InstitutionOnboardingRequest onboardingRequest = new InstitutionOnboardingRequest();
        onboardingRequest.pricingPlan(onboarding.getPricingPlan());
        onboardingRequest.productId(onboarding.getProductId());
        onboardingRequest.setTokenId(onboarding.getId());
        Optional.ofNullable(onboarding.getActivatedAt())
                .ifPresent(date -> onboardingRequest.setActivatedAt(date.atZone(ZoneId.systemDefault()).toOffsetDateTime()));

        if (Objects.nonNull(onboarding.getBilling())) {
            BillingRequest billingRequest = new BillingRequest();
            billingRequest.recipientCode(onboarding.getBilling().getRecipientCode());
            billingRequest.publicServices(onboarding.getBilling().isPublicServices());
            billingRequest.vatNumber(onboarding.getBilling().getVatNumber());
            billingRequest.setTaxCodeInvoicing(onboarding.getBilling().getTaxCodeInvoicing());
            onboardingRequest.billing(billingRequest);
        }

        onboardingRequest.setOrigin(onboarding.getInstitution().getOrigin().name());
        onboardingRequest.setOriginId(onboarding.getInstitution().getOriginId());
        onboardingRequest.setInstitutionType(InstitutionOnboardingRequest.InstitutionTypeEnum.valueOf(onboarding.getInstitution().getInstitutionType().name()));
        onboardingRequest.setIsAggregator(onboarding.getIsAggregator());
        //If contract exists we send the path of the contract
        if (!onboarding.getInstitution().getInstitutionType().equals(InstitutionType.PG)) {
            DocumentResponse document = documentService.getDocumentByOnboardingIdOrNull(onboarding.getId());
            if (Objects.nonNull(document)) {
                onboardingRequest.setContractPath(document.getContractSigned());
            } else {
                log.warn("Document not found for onboarding {}, skipping contract path", onboarding.getId());
            }
        }
        institutionApi.onboardingInstitutionUsingPOST(onboarding.getInstitution().getId(), onboardingRequest);
    }

    // TEMPORARY SELC-9929/SELC-9932: shared by persistOnboarding and persistUsers; remove with the flag.
    private boolean isConflictingRtpOnboardingToSkip(Onboarding onboarding) {
        return skipPersistOnExistingRtpOnboarding
                && PROD_RTP.getValue().equals(onboarding.getProductId())
                && hasCompletedOnboardingWithDifferentInstitutionType(onboarding);
    }

    // TEMPORARY SELC-9929: remove when institution-ms supports multiple institution types per product.
    private boolean hasCompletedOnboardingWithDifferentInstitutionType(Onboarding onboarding) {
        Institution institution = onboarding.getInstitution();
        return onboardingRepository
                .findByFilters(
                        institution.getTaxCode(),
                        institution.getSubunitCode(),
                        institution.getOrigin().name(),
                        institution.getOriginId(),
                        onboarding.getProductId())
                .stream()
                .filter(completed -> !Objects.equals(completed.getId(), onboarding.getId()))
                .map(Onboarding::getInstitution)
                .filter(Objects::nonNull)
                .anyMatch(
                        completedInstitution ->
                                !Objects.equals(
                                        completedInstitution.getInstitutionType(),
                                        institution.getInstitutionType()));
    }

    @Override
    public void persistActivatedAt(Onboarding onboarding) {
        if (Objects.isNull(onboarding.getActivatedAt())) {
            LocalDateTime now = LocalDateTime.now();
            onboardingRepository
                    .update("activatedAt = ?1 and updatedAt = ?2 ", now, now)
                    .where("_id", onboarding.getId());
        }
    }

    @Override
    public void rejectOutdatedOnboardings(Onboarding onboarding) {
        Document query = new Document()
                .append("productId", onboarding.getProductId())
                .append("institution.origin", onboarding.getInstitution().getOrigin().name())
                .append("institution.originId", onboarding.getInstitution().getOriginId())
                .append("_id", new Document("$ne", onboarding.getId()))
                .append(STATUS, new Document("$in", List.of(
                        OnboardingStatus.PENDING.name(),
                        OnboardingStatus.TOBEVALIDATED.name())));
        if (Objects.nonNull(onboarding.getInstitution().getInstitutionType())) {
            query.append("institution.institutionType", onboarding.getInstitution().getInstitutionType().name());
        }

        onboardingRepositoryService.closeByQuery(query, REJECTED.name(), LocalDateTime.now());
    }

    @Override
    public void overridePendingOnboardings(Onboarding onboarding) {
        if (CONTRACT_UPDATE.equals(onboarding.getWorkflowType())) {
            Document contractUpdateQuery = new Document()
                    .append("referenceOnboardingId", onboarding.getReferenceOnboardingId())
                    .append("workflowType", CONTRACT_UPDATE.name())
                    .append("_id", new Document("$ne", onboarding.getId()))
                    .append(STATUS, new Document("$in", List.of(
                            OnboardingStatus.REQUEST.name(), OnboardingStatus.PENDING.name())));
            if (Objects.nonNull(onboarding.getInstitution().getInstitutionType())) {
                contractUpdateQuery.append("institution.institutionType", onboarding.getInstitution().getInstitutionType().name());
            }
            onboardingRepositoryService.closeByQuery(
                    contractUpdateQuery, OnboardingStatus.OVERRIDDEN.name(), LocalDateTime.now());
            return;
        }

        Institution institution = onboarding.getInstitution();

        Set<String> excludedStatuses = Set.of(
                OnboardingStatus.COMPLETED.name(),
                OnboardingStatus.DELETED.name(),
                OnboardingStatus.REJECTED.name());

        Document query = new Document()
                .append("institution.taxCode", institution.getTaxCode())
                .append("institution.origin", institution.getOrigin().name())
                .append("institution.originId", institution.getOriginId())
                .append("productId", onboarding.getProductId())
                .append("_id", new Document("$ne", onboarding.getId()))
                .append(STATUS, new Document("$nin", excludedStatuses));

        if (StringUtils.isNotBlank(institution.getSubunitCode())) {
            query.append("institution.subunitCode", institution.getSubunitCode());
        }
        if (Objects.nonNull(institution.getInstitutionType())) {
            query.append("institution.institutionType", institution.getInstitutionType().name());
        }

        onboardingRepositoryService.closeByQuery(query, OnboardingStatus.OVERRIDDEN.name(), LocalDateTime.now());
    }

    @Override
    public void syncProductUsers(Onboarding onboarding) {
        UpdateProductUsersDto request = new UpdateProductUsersDto()
                .institutionDescription(onboarding.getInstitution().getDescription())
                .institutionRootName(onboarding.getInstitution().getParentDescription())
                .tokenId(onboarding.getId())
                .users(onboarding.getUsers().stream()
                        .map(user -> new ProductUser()
                                .userId(user.getId())
                                .role(productMapper.setRole(user))
                                .productRoles(productMapper.setProductRoles(user))
                                .userMailUuid(user.getUserMailUuid()))
                        .toList());
        try (Response response = userInstitutionApi.updateProductUsers(
                onboarding.getInstitution().getId(), onboarding.getProductId(), request)) {
            if (!SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
                throw new GenericOnboardingException("Impossible to update product users for onboarding: " + onboarding.getId());
            }
        }
    }

    @Override
    public void activateContract(Onboarding onboarding) {
        try (Response response = documentService.activateContract(onboarding.getId())) {
            if (!SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
                throw new GenericOnboardingException("Impossible to activate contract for onboarding: " + onboarding.getId());
            }
        }
    }

    @Override
    public void clearContractUpdateRequired(Onboarding onboarding) {
        // activatedAt is persisted by a previous activity and is not available on the orchestrator input
        LocalDateTime activatedAt = onboardingRepository.findByIdOptional(onboarding.getId())
                .map(Onboarding::getActivatedAt)
                .orElseThrow(() -> new GenericOnboardingException("ActivatedAt not found for onboarding: " + onboarding.getId()));
        // single write, only while the flag is set, so that the CDC emits exactly one event for the adhesion
        onboardingRepository.mongoCollection().updateOne(
                new Document("_id", onboarding.getReferenceOnboardingId()).append("contractUpdateRequired", true),
                new Document("$set", new Document()
                        .append("contractUpdateRequired", false)
                        .append(UPDATED_AT, activatedAt)));
    }

    @Override
    public void sendCompletedEmailAggregate(Onboarding onboarding) {
        List<String> destinationMails = getDestinationMails(onboarding);
        destinationMails.add(onboarding.getInstitution().getDigitalAddress());
        notificationService.sendCompletedEmailAggregate(onboarding.getAggregator().getDescription(), destinationMails);
    }

    @Override
    public String createAggregateOnboardingRequest(OnboardingAggregateOrchestratorInput onboardingAggregateOrchestratorInput) {
        setAggregatorInstitutionId(onboardingAggregateOrchestratorInput);
        Onboarding onboardingToUpdate = onboardingMapper.mapToOnboarding(onboardingAggregateOrchestratorInput);
        onboardingToUpdate.setWorkflowType(CONFIRMATION_AGGREGATE);
        onboardingToUpdate.setStatus(OnboardingStatus.PENDING);
        onboardingToUpdate.setId(WorkflowIds.childOnboardingId(
                onboardingAggregateOrchestratorInput.getId(),
                onboardingToUpdate.getInstitution().getTaxCode(),
                onboardingToUpdate.getInstitution().getSubunitCode()));
        if (!onboardingRepositoryService.insertIfAbsent(onboardingToUpdate)) {
            // Same child after a retry or a restart of the parent: a failed one starts again.
            onboardingRepositoryService.updateStatus(
                    onboardingToUpdate.getId(), OnboardingStatus.FAILED.name(), OnboardingStatus.PENDING.name(),
                    LocalDateTime.now());
        }
        return onboardingToUpdate.getId();
    }

    @Override
    public void sendTestEmail() {
        notificationService.sendTestEmail();
    }

    @Override
    public String existsDelegation(OnboardingAggregateOrchestratorInput input) {
        boolean existsDelegation = false;

        if (Objects.nonNull(input) && Objects.nonNull(input.getInstitution()) && Objects.nonNull(input.getAggregate())) {
            try {
                setAggregatorInstitutionId(input);

                DelegationWithPaginationResponse delegationWithPaginationResponse = delegationApi.getDelegationsUsingGET1(null, input.getInstitution().getId(), null, null,
                        input.getAggregate().getTaxCode(), null, null, null);
                if (Objects.nonNull(delegationWithPaginationResponse) && !CollectionUtils.isEmpty(delegationWithPaginationResponse.getDelegations())) {
                    existsDelegation = delegationWithPaginationResponse.getDelegations().stream().anyMatch(delegation -> ACTIVE.equals(delegation.getStatus()));
                }
            } catch (WebApplicationException e) {
                throw new GenericOnboardingException(String.format("Error during retrieve delegation %s", e.getMessage()), e);
            }
        }
        return Boolean.toString(existsDelegation);
    }

    @Override
    public String verifyOnboardingAggregate(OnboardingAggregateOrchestratorInput input) {
        if (Objects.isNull(input.getInstitution().getId())) {
            input.getInstitution().setId(
                    onboardingRepository.findByFilters(
                                    input.getInstitution().getTaxCode(),
                                    null,
                                    input.getInstitution().getOrigin().getValue(),
                                    input.getInstitution().getOriginId(),
                                    input.getProductId())
                            .stream()
                            .findFirst()
                            .map(onboardingAggregator -> onboardingAggregator.getInstitution().getId())
                            .orElseThrow(() -> new GenericOnboardingException("Onboarding not found"))
            );
        }

        if (Objects.isNull(input.getAggregate().getId())) {
            onboardingRepository.findByFilters(
                            input.getAggregate().getTaxCode(),
                            input.getAggregate().getSubunitCode(),
                            input.getAggregate().getOrigin().getValue(),
                            input.getAggregate().getOriginId(),
                            input.getProductId())
                    .stream()
                    .findFirst()
                    .ifPresent(onboardingAggregate ->
                            input.getAggregate().setId(onboardingAggregate.getInstitution().getId())
                    );
        }
        Onboarding onboardingAggregate = onboardingMapper.mapToOnboarding(input);
        try {
            return objectMapper.writeValueAsString(onboardingAggregate);
        } catch (JsonProcessingException e) {
            throw new GenericOnboardingException(e.getMessage());
        }
    }

    @Override
    public String resolveAggregatorInstitutionId(Onboarding onboarding) {
      fillInstitutionIdIfNull(onboarding);
      try {
            return objectMapper.writeValueAsString(onboarding);
        } catch (JsonProcessingException e) {
            throw new GenericOnboardingException(e.getMessage());
        }
    }

  private void fillInstitutionIdIfNull(Onboarding onboarding) {
    if (Objects.isNull(onboarding.getInstitution().getId())) {
        Optional<Onboarding> onboardingAggregator = onboardingRepository.findByFilters(
                        onboarding.getInstitution().getTaxCode(), null,
                        onboarding.getInstitution().getOrigin().getValue(),
                        onboarding.getInstitution().getOriginId(), onboarding.getProductId()).stream()
                .findFirst();
        if (onboardingAggregator.isPresent()) {
          updateInstitutionId(onboarding, onboardingAggregator.get());
        } else {
            log.warn("Aggregator onboarding not found for onboarding {}, leaving institution id unresolved", onboarding.getId());
        }
    }
  }

  private void updateInstitutionId(Onboarding onboarding, Onboarding fromDB) {
    String institutionId = fromDB.getInstitution().getId();
    onboarding.getInstitution().setId(institutionId);
    onboardingRepository.update("institution.id = ?1", institutionId)
            .where("_id", onboarding.getId());
  }

  private void setAggregatorInstitutionId(OnboardingAggregateOrchestratorInput input) {
        if (Objects.isNull(input.getInstitution().getId())) {
            Onboarding onboardingAggregator = onboardingRepository.findByFilters(input.getInstitution().getTaxCode(),
                            null, input.getInstitution().getOrigin().getValue(),
                            input.getInstitution().getOriginId(), input.getProductId()).stream()
                    .findFirst()
                    .orElseThrow(() -> new GenericOnboardingException("Onboarding not found"));
            input.getInstitution().setId(onboardingAggregator.getInstitution().getId());
            onboardingRepository.update("institution.id = ?1", onboardingAggregator.getInstitution().getId())
                    .where("_id", input.getId());
        }
    }

    private void setGSPCategory(InstitutionRequest institutionRequest) {
        AttributesRequest category = new AttributesRequest();
        category.setCode("L37");
        category.setDescription("Gestori di Pubblici Servizi");
        institutionRequest.setAttributes(List.of(category));
    }

    private boolean isInstitutionPresentOnIpa(Institution institution) {
        try {
            if (InstitutionPaSubunitType.AOO.equals(institution.getSubunitType())) {
                aooApi.findByUnicodeUsingGET(institution.getSubunitCode(), null);
            } else if (InstitutionPaSubunitType.UO.equals(institution.getSubunitType())) {
                uoApi.findByUnicodeUsingGET1(institution.getSubunitCode(), null);
            } else {
                institutionRegistryProxyApi.findInstitutionUsingGET(institution.getTaxCode(), null, null);
            }
            return true;
        } catch (WebApplicationException e) {
            if (e.getResponse().getStatus() == 404) {
                String identifier = institution.getSubunitCode() != null ? institution.getSubunitCode() : institution.getTaxCode();
                throw new ResourceNotFoundException(String.format("Institution with code '%s' not found in the IPA registry", identifier));
            }
            throw new GenericOnboardingException(e.getMessage(), e);
        }
    }

    private InstitutionsResponse getInstitutions(Institution institution) {
        InstitutionsResponse institutionsResponse;

        if (StringUtils.isNotBlank(institution.getTaxCode())) {
            institutionsResponse = institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), institution.getSubunitCode(), null, null, null, null);
        } else {
            String origin = Objects.nonNull(institution.getOrigin()) ? institution.getOrigin().getValue() : null;
            institutionsResponse = institutionApi.getInstitutionsUsingGET(null, null, origin, institution.getOriginId(), null, null);
        }
        return institutionsResponse;
    }

    /**
     * Function that creates institution based on institution type and Origin,
     * Origin indicates which is the indexes where data come from, for ex. IPA comes from index of Pubbliche Amministrazioni
     * Look at <a href="https://pagopa.atlassian.net/wiki/spaces/SCP/pages/708804909/Glossario">...</a> for more information about institution type and indexes
     */
    private InstitutionResponse createInstitution(Institution institution) {

        if (InstitutionType.SA.equals(institution.getInstitutionType())
                && Origin.ANAC.equals(institution.getOrigin())) {

            return institutionApi.createInstitutionFromAnacUsingPOST(institutionMapper.toInstitutionRequest(institution));
        }

        if (InstitutionType.AS.equals(institution.getInstitutionType())
                && Origin.IVASS.equals(institution.getOrigin())) {

            return institutionApi.createInstitutionFromIvassUsingPOST(institutionMapper.toInstitutionRequest(institution));
        }

        if (InstitutionType.PG.equals(institution.getInstitutionType()) &&
                (Origin.INFOCAMERE.equals(institution.getOrigin()) || Origin.ADE.equals(institution.getOrigin()))) {

            return institutionApi.createInstitutionFromInfocamereUsingPOST(institutionMapper.toInstitutionRequest(institution));
        }

        if (Origin.IPA.name().equalsIgnoreCase(institution.getOrigin().name()) && isInstitutionPresentOnIpa(institution)) {

            InstitutionFromIpaPost fromIpaPost = new InstitutionFromIpaPost();
            fromIpaPost.setTaxCode(institution.getTaxCode());
            fromIpaPost.setRea(institution.getRea());
            fromIpaPost.setShareCapital(institution.getShareCapital());
            fromIpaPost.setBusinessRegisterPlace(institution.getBusinessRegisterPlace());
            fromIpaPost.setGeographicTaxonomies(Optional.ofNullable(institution.getGeographicTaxonomies())
                    .map(geographicTaxonomies -> geographicTaxonomies.stream().map(institutionMapper::toGeographicTaxonomy).toList())
                    .orElse(List.of()));
            fromIpaPost.setInstitutionType(InstitutionFromIpaPost.InstitutionTypeEnum.valueOf(institution.getInstitutionType().name()));
            if (Objects.nonNull(institution.getSubunitType())) {
                fromIpaPost.setSubunitCode(institution.getSubunitCode());
                fromIpaPost.setSubunitType(InstitutionFromIpaPost.SubunitTypeEnum.valueOf(institution.getSubunitType().name()));
            }
            return institutionApi.createInstitutionFromIpaUsingPOST(fromIpaPost);
        }

        InstitutionRequest institutionRequest = institutionMapper.toInstitutionRequest(institution);
        // Override category in case of GSP not present in IPA
        if (InstitutionType.GSP.equals(institution.getInstitutionType()) && !Origin.IPA.equals(institution.getOrigin())) {
            setGSPCategory(institutionRequest);
        }
        return institutionApi.createInstitutionUsingPOST(institutionMapper.toInstitutionRequest(institution));
    }

    private List<String> getDestinationMails(Onboarding onboarding) {
        return onboarding.getUsers().stream()
                .filter(userToOnboard -> MANAGER.equals(userToOnboard.getRole()))
                .map(userToOnboard -> Optional.ofNullable(userRegistryApi.findByIdUsingGET(USERS_FIELD_LIST, userToOnboard.getId()))
                        .filter(userResource -> Objects.nonNull(userResource.getWorkContacts())
                                && userResource.getWorkContacts().containsKey(userToOnboard.getUserMailUuid()))
                        .map(user -> user.getWorkContacts().get(userToOnboard.getUserMailUuid()))
                )
                .filter(Optional::isPresent)
                .map(Optional::get)
                .map(workContract -> Optional.ofNullable(workContract.getEmail()).map(email -> email.getValue()).orElse(null))
                .filter(StringUtils::isNotBlank)
                .collect(Collectors.toCollection(ArrayList::new));
    }

    @Override
    public List<DelegationResponse> retrieveAggregates(Onboarding onboarding) {
        String institutionId = onboarding.getInstitution().getId();
        String productId = onboarding.getProductId();
        DelegationWithPaginationResponse delegations = delegationApi.getDelegationsUsingGET1(null, institutionId, productId, null, null, null, null, null);
        return delegations.getDelegations();
    }

}
