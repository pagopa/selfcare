package it.pagopa.selfcare.onboarding.service.impl;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import it.pagopa.selfcare.onboarding.common.DocumentType;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.common.ProductId;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.constants.CustomError;
import it.pagopa.selfcare.onboarding.controller.request.AggregateInstitutionRequest;
import it.pagopa.selfcare.onboarding.controller.request.ApproveRequest;
import it.pagopa.selfcare.onboarding.controller.request.CheckManagerRequest;
import it.pagopa.selfcare.onboarding.controller.request.OnboardingContractUpdateRequest;
import it.pagopa.selfcare.onboarding.controller.request.OnboardingImportContract;
import it.pagopa.selfcare.onboarding.controller.request.OnboardingUserRequest;
import it.pagopa.selfcare.onboarding.controller.request.ReasonRequest;
import it.pagopa.selfcare.onboarding.controller.request.UserRequest;
import it.pagopa.selfcare.onboarding.controller.request.UserRequesterDto;
import it.pagopa.selfcare.onboarding.controller.response.OnboardingGet;
import it.pagopa.selfcare.onboarding.controller.response.OnboardingGetResponse;
import it.pagopa.selfcare.onboarding.controller.response.OnboardingResponse;
import it.pagopa.selfcare.onboarding.entity.CheckManagerResponse;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.registry.RegistryManager;
import it.pagopa.selfcare.onboarding.entity.registry.RegistryResourceFactory;
import it.pagopa.selfcare.onboarding.exception.IncrementRequiredException;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.OnboardingNotAllowedException;
import it.pagopa.selfcare.onboarding.exception.PayloadTooLargeException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.factory.OnboardingResponseFactory;
import it.pagopa.selfcare.onboarding.mapper.OnboardingDocumentMapper;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.model.FormItem;
import it.pagopa.selfcare.onboarding.model.OnboardingGetFilters;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.OrchestrationService;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingAdmission;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingAdmissionHelper;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingPersistenceHelper;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingPgHelper;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingQueryHelper;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingValidationHelper;
import it.pagopa.selfcare.onboarding.service.helper.UserRegistryHelper;
import it.pagopa.selfcare.onboarding.service.helper.WorkflowAssignmentHelper;
import it.pagopa.selfcare.onboarding.service.helper.WorkflowCommandHelper;
import it.pagopa.selfcare.onboarding.service.util.OnboardingUtils;
import it.pagopa.selfcare.onboarding.service.util.ProductConfigUtils;
import it.pagopa.selfcare.onboarding.util.QueryUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections.CollectionUtils;
import org.bson.Document;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.execution.CommandState;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.openapi.quarkus.core_json.api.OnboardingApi;
import org.openapi.quarkus.document_json.api.DocumentContentControllerApi;
import org.openapi.quarkus.product_json.model.OnboardingChannel;
import org.openapi.quarkus.product_json.model.OnboardingDecisionResponse;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.RequiredDocumentResponse;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED;
import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.PENDING;
import static it.pagopa.selfcare.onboarding.common.WorkflowType.CONTRACT_UPDATE;
import static it.pagopa.selfcare.onboarding.common.WorkflowType.USERS;
import static it.pagopa.selfcare.onboarding.constants.CustomError.DEFAULT_ERROR;
import static it.pagopa.selfcare.onboarding.constants.CustomError.UNABLE_TO_COMPLETE_THE_ONBOARDING_FOR_INSTITUTION_FOR_PRODUCT_DISMISSED;
import static it.pagopa.selfcare.onboarding.util.ErrorMessage.ONBOARDING_NOT_PENDING;

@Slf4j
@ApplicationScoped
public class OnboardingServiceDefault implements OnboardingService {

    public static final String GSP_CATEGORY_INSTITUTION_TYPE = "L37";
    public static final String SCEC_CATEGORY_INSTITUTION_TYPE = "S01G";
    private static final String TIMEOUT_ORCHESTRATION_RESPONSE = "70";
    private static final Consumer<OnboardingDecisionResponse> NO_SETTINGS = decision -> { };
  private static final String STATUS = "status";
  private static final String UPDATED_AT = "updatedAt";

  // -------------------------------------------------------------------------
    // Injected dependencies
    // -------------------------------------------------------------------------

    @RestClient @Inject OnboardingApi onboardingApi;

    @Inject OnboardingMapper onboardingMapper;
    @Inject OnboardingResponseFactory onboardingResponseFactory;
    @Inject OnboardingDocumentMapper onboardingDocumentMapper;
    @Inject RegistryResourceFactory registryResourceFactory;
    @Inject OrchestrationService orchestrationService;
    @Inject WorkflowAssignmentHelper workflowAssignmentHelper;
    @Inject WorkflowCommandHelper workflowCommandHelper;
    @Inject DocumentService documentService;
    @Inject it.pagopa.selfcare.onboarding.service.ProductService productService;

    // Helpers
    @Inject
    UserRegistryHelper userRegistryHelper;
    @Inject
    OnboardingValidationHelper validationHelper;
    @Inject
    OnboardingAdmissionHelper admissionHelper;
    @Inject
    OnboardingPgHelper pgHelper;
    @Inject
    OnboardingPersistenceHelper persistenceHelper;
    @Inject
    OnboardingQueryHelper queryHelper;
    @Inject
    OnboardingRepository onboardingRepository;
    @Inject OnboardingUtils onboardingUtils;

    @Inject TenantContext tenantContext;

    @ConfigProperty(name = "onboarding-ms.required-documents.enabled")
    boolean requiredDocumentsEnabled;

    /** Tenants with the required-documents flow; empty means every tenant. */
    @ConfigProperty(name = "onboarding-ms.required-documents.tenants")
    Optional<List<String>> requiredDocumentsTenants;

    // -------------------------------------------------------------------------
    // Public interface — onboarding flows
    // -------------------------------------------------------------------------

    @Override
    public Uni<OnboardingResponse> onboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                               List<AggregateInstitutionRequest> aggregates,
                                               UserRequesterDto userRequester) {
        log.info("Starting onboarding: description={}, origin={}, institutionType={}",
                onboarding.getInstitution().getDescription(), onboarding.getInstitution().getOrigin(),
                onboarding.getInstitution().getInstitutionType());
        return validationHelper.validateGeographicData(onboarding.getInstitution())
                .chain(() -> fillUsersAndOnboarding(onboarding, userRequests, aggregates, false, userRequester,
                        admissionHelper.admit(onboarding, OnboardingChannel.SELF_SERVICE, null,
                                decision -> applySelfServiceDecision(onboarding, decision))));
    }

    /**
     * A self-service onboarding starts in REQUESTING, waiting for the documents, when the required-documents
     * flow is enabled and product-ms requires documents for the institution; otherwise in REQUEST.
     */
    private void applySelfServiceDecision(Onboarding onboarding, OnboardingDecisionResponse decision) {
        boolean requiresDocuments = requiredDocumentsEnabledFor(onboarding)
                && CollectionUtils.isNotEmpty(decision.getRequiredDocuments());
        OnboardingStatus initialStatus = requiresDocuments ? OnboardingStatus.REQUESTING : OnboardingStatus.REQUEST;
        onboarding.setStatus(initialStatus);
        onboarding.setExpiringDate(expiringDate(decision));
        log.info("Required documents={} for institution {}: initial onboarding status set to {}",
                requiresDocuments, onboarding.getInstitution().getDescription(), initialStatus);
    }

    /**
     * The required-documents flow is enabled when the global flag is on and the tenant of the onboarding
     * is in {@code onboarding-ms.required-documents.tenants} (empty list: every tenant).
     */
    boolean requiredDocumentsEnabledFor(Onboarding onboarding) {
        if (!requiredDocumentsEnabled) {
            return false;
        }
        List<String> tenants = requiredDocumentsTenants.orElse(List.of()).stream()
                .filter(tenant -> !tenant.isBlank())
                .map(tenant -> tenant.trim().toUpperCase(Locale.ROOT))
                .toList();
        if (tenants.isEmpty()) {
            return true;
        }
        String tenant = Optional.ofNullable(onboarding.getTenantId())
                .filter(tenantId -> !tenantId.isBlank())
                .orElseGet(() -> tenantContext.isInitialized() ? tenantContext.requiredTenantId() : null);
        return tenant != null && tenants.contains(tenant.trim().toUpperCase(Locale.ROOT));
    }

    @Override
    public Uni<OnboardingResponse> onboardingIncrement(Onboarding onboarding, List<UserRequest> userRequests,
                                                        List<AggregateInstitutionRequest> aggregates,
                                                        UserRequesterDto userRequester) {
        onboarding.setStatus(PENDING);
        log.info("Starting onboardingIncrement: description={}, origin={}, institutionType={}",
                onboarding.getInstitution().getDescription(), onboarding.getInstitution().getOrigin(),
                onboarding.getInstitution().getInstitutionType());
        return persistenceHelper.addReferencedOnboardingId(onboarding)
                .flatMap(o -> fillUsersAndOnboarding(o, userRequests, aggregates, true, userRequester,
                        admitManaged(o, WorkflowType.INCREMENT_REGISTRATION_AGGREGATOR,
                                decision -> o.setExpiringDate(expiringDate(decision)))));
    }

    @Override
    public Uni<OnboardingResponse> onboardingUsers(OnboardingUserRequest request, String userId,
                                                    WorkflowType workflowType) {
        log.info("Starting onboardingUsers: origin={}, institutionType={}, workflowType={}",
                request.getOrigin(), request.getInstitutionType(), workflowType);
        return computeExpiry(request.getProductId(), null)
                .onItem().transformToUni(expiringDate -> {
                    Onboarding onboarding = onboardingMapper.toEntity(request, userId, workflowType);
                    onboarding.setInstitution(buildInstitution(request.getTaxCode(), request.getSubunitCode(),
                            request.getInstitutionType(), request.getOrigin(), request.getOriginId()));
                    onboarding.setExpiringDate(expiringDate);
                    return persistReferencedOnboarding(onboarding, request.getUsers(), false);
                });
    }

    @Override
    public Uni<OnboardingResponse> onboardingContractUpdate(OnboardingContractUpdateRequest request, String userId) {
        log.info("Starting onboardingContractUpdate: origin={}, institutionType={}",
                request.getOrigin(), request.getInstitutionType());
        Onboarding onboarding = onboardingMapper.toEntity(request, userId, CONTRACT_UPDATE);
        onboarding.setInstitution(buildInstitution(request.getTaxCode(), request.getSubunitCode(),
                request.getInstitutionType(), request.getOrigin(), request.getOriginId()));
        onboarding.setExpiringDate(LocalDateTime.now().plusDays(90));
        return persistReferencedOnboarding(onboarding, request.getUsers(), true);
    }

    private Institution buildInstitution(String taxCode, String subunitCode, InstitutionType institutionType,
                                         String origin, String originId) {
        Institution institution = new Institution();
        institution.setTaxCode(taxCode);
        institution.setSubunitCode(subunitCode);
        institution.setInstitutionType(institutionType);
        if (Objects.nonNull(origin)) {
            institution.setOrigin(Origin.valueOf(origin));
        }
        institution.setOriginId(originId);
        return institution;
    }

    @Override
    public Uni<OnboardingResponse> onboardingCompletion(Onboarding onboarding, List<UserRequest> userRequests,
                                                         UserRequesterDto userRequester) {
        onboarding.setStatus(OnboardingStatus.REQUEST);
        return fillUsersAndOnboarding(onboarding, userRequests, null, false, userRequester,
                admitManaged(onboarding, WorkflowType.CONFIRMATION, NO_SETTINGS));
    }

    @Override
    public Uni<OnboardingResponse> onboardingPgCompletion(Onboarding onboarding, List<UserRequest> userRequests) {
        onboarding.setStatus(PENDING);
        return fillUsersAndOnboarding(onboarding, userRequests, null, false, null,
                admissionHelper.admit(onboarding, OnboardingChannel.SELF_SERVICE, WorkflowType.CONFIRMATION,
                        NO_SETTINGS));
    }

    @Override
    public Uni<OnboardingResponse> onboardingAggregationCompletion(Onboarding onboarding,
                                                                    List<UserRequest> userRequests,
                                                                    List<AggregateInstitutionRequest> aggregates,
                                                                    UserRequesterDto userRequester) {
        onboarding.setStatus(OnboardingStatus.REQUEST);
        return fillUsersAndOnboarding(onboarding, userRequests, aggregates, false, null,
                admitManaged(onboarding, WorkflowType.CONFIRMATION_AGGREGATOR, NO_SETTINGS));
    }

    @Override
    public Uni<OnboardingResponse> onboardingAggregationImport(Onboarding onboarding,
                                                                OnboardingImportContract contractImported,
                                                                List<UserRequest> userRequests,
                                                                List<AggregateInstitutionRequest> aggregates,
                                                                UserRequesterDto userRequester) {
        onboarding.setStatus(PENDING);
        return validationHelper.validateGeographicData(onboarding.getInstitution())
                .chain(() -> fillUsersAndOnboardingForImport(onboarding, userRequests, aggregates,
                        contractImported, userRequester,
                        admitManaged(onboarding, WorkflowType.IMPORT_AGGREGATION, NO_SETTINGS)));
    }

    @Override
    public Uni<OnboardingResponse> onboardingImport(Onboarding onboarding, List<UserRequest> userRequests,
                                                     OnboardingImportContract contractImported,
                                                     UserRequesterDto userRequester) {
        onboarding.setStatus(PENDING);
        return validationHelper.validateGeographicData(onboarding.getInstitution())
                .chain(() -> fillUsersAndOnboardingForImport(onboarding, userRequests, null, contractImported,
                        userRequester, admitManaged(onboarding, WorkflowType.IMPORT, NO_SETTINGS)));
    }

    @Override
    public Uni<OnboardingResponse> onboardingUserPg(Onboarding onboarding, List<UserRequest> userRequests) {
        return pgHelper.onboardingUserPg(onboarding, userRequests);
    }

    // -------------------------------------------------------------------------
    // Public interface — lifecycle management
    // -------------------------------------------------------------------------

  @Override
  public Uni<OnboardingGet> approve(String onboardingId, ApproveRequest approveRequest) {
    return queryHelper.retrieveOnboardingAndCheckIfExpired(onboardingId)
      .onItem().transformToUni(queryHelper::checkIfToBeValidated)
      .call(onboarding ->
        getProductByOnboarding(onboarding)
          .chain(product ->
            validationHelper.verifyAlreadyOnboarding(
              onboarding.getInstitution(), product))
          .replaceWith(onboarding))
      .call(onboarding ->
        WorkflowCommandHelper.isRunByWorker(onboarding)
          ? workflowCommandHelper.recordApproval(onboarding, approveRequest)
          : queryHelper.updateApproverUserUuid(onboardingId, approveRequest))
      .call(onboarding -> workflowCommandHelper.start(onboarding, null))
      .flatMap(onboardingResponseFactory::toGetResponse);
  }

    @Override
    public Uni<Onboarding> uploadContractSigned(String onboardingId, FormItem formItem) {
        return queryHelper.retrieveOnboarding(onboardingId)
                .onItem().transformToUni(queryHelper::checkIfCompleted)
                .onItem().transformToUni(onboarding ->
                        userRegistryHelper.retrieveOnboardingUserFiscalCodeList(onboarding)
                                .onItem().transformToUni(fiscalCodes ->
                                        uploadSignedContractAndUpdateDocument(onboarding, formItem, true,
                                                DocumentType.INSTITUTION, fiscalCodes)
                                                .onItem().invoke(ignore -> onboarding.setUpdatedAt(LocalDateTime.now()))
                                                .replaceWith(onboarding)))
                .onItem().transformToUni(onboarding ->
                        updateOnboarding(onboardingId, onboarding)
                                .onItem().transformToUni(ignore ->
                                        onboardingUtils.ensureSuccessfulDocumentResponse(
                                                documentService.updateDocumentUpdatedAt(onboardingId),
                                                "updateDocumentUpdatedAt", onboardingId))
                                .replaceWith(onboarding));
    }

    @Override
    public Uni<Onboarding> complete(String onboardingId, FormItem formItem) {
        return completeInternal(onboardingId, formItem, false, false);
    }

    @Override
    public Uni<Onboarding> completeWithoutSignatureVerification(String onboardingId, FormItem formItem) {
        return completeInternal(onboardingId, formItem, true, false);
    }

    @Override
    public Uni<Onboarding> completeOnboardingUsers(String onboardingId, FormItem formItem) {
        return completeInternal(onboardingId, formItem, false, true);
    }

    @Override
    public Uni<Long> rejectOnboarding(String onboardingId, ReasonRequest reason) {
        return onboardingRepository.findById(onboardingId)
                .onItem().transformToUni(o ->
                        COMPLETED.equals(o.getStatus())
                                ? Uni.createFrom().failure(new InvalidRequestException(
                                        String.format("Onboarding with id %s is COMPLETED!", onboardingId)))
                                : Uni.createFrom().item(o))
                .onItem().transformToUni(onboarding ->
                        (WorkflowCommandHelper.isRunByWorker(onboarding)
                                ? workflowCommandHelper.recordRejection(onboarding, reason).replaceWith(1L)
                                : queryHelper.updateReasonForRejectAndUpdateStatus(onboardingId, reason))
                                .onItem().call(() -> workflowCommandHelper.start(onboarding, "60")));
    }

    @Override
    public Uni<Long> deleteOnboarding(String onboardingId) {
        log.info("Deleting onboarding with id {}", onboardingId);
        return onboardingRepository.findById(onboardingId)
                .onItem().transformToUni(o -> validateOnboardingForDeletion(o, onboardingId))
                .onItem().transformToUni(o ->
                        USERS.equals(o.getWorkflowType()) || CONTRACT_UPDATE.equals(o.getWorkflowType())
                                ? Uni.createFrom().failure(new InvalidRequestException(
                                        String.format("Onboarding with id %s can't be deleted", onboardingId)))
                                : Uni.createFrom().item(o))
                .onItem().transformToUni(o -> {
                    Map<String, Object> params = Map.of(
                      STATUS, OnboardingStatus.DELETED.name(),
                            UPDATED_AT, LocalDateTime.now(),
                            "deletedAt", LocalDateTime.now());
                    return queryHelper.overrideStatus(o, params);
                })
                .onItem().transformToUni(onboarding ->
                        orchestrationService.triggerOrchestrationDeleteInstitutionAndUser(onboardingId)
                                .map(ignore -> onboarding));
    }

    @Override
    public Uni<Long> deleteOnboardingUser(String onboardingId, String userId) {
        log.info("Deleting user onboarding with id {} for userId {}", onboardingId, userId);
        return onboardingRepository.findById(onboardingId)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(
                        String.format("Onboarding with id %s not found", onboardingId)))
                .onItem().transformToUni(o -> validateOnboardingForDeletion(o, onboardingId))
                .onItem().transformToUni(o -> {
                    if (!USERS.equals(o.getWorkflowType())) {
                        return Uni.createFrom().failure(new InvalidRequestException(
                                String.format("Onboarding with id %s is not of type USERS", onboardingId)));
                    }
                    return Uni.createFrom().item(o);
                })
                .onItem().transformToUni(o -> validateUserRoleForDeletion(o, userId))
                .onItem().transformToUni(o ->
                        onboardingUtils.ensureSuccessfulDocumentResponse(
                                documentService.deleteContract(onboardingId),
                                "deleteContract", onboardingId)
                                .replaceWith(o))
                .onItem().transformToUni(o -> {
                    Map<String, Object> params = Map.of(
                      STATUS, OnboardingStatus.DELETED.name(),
                            UPDATED_AT, LocalDateTime.now(),
                            "deletedAt", LocalDateTime.now());
                    return queryHelper.overrideStatus(o, params);
                });
    }

    // -------------------------------------------------------------------------
    // Public interface — queries
    // -------------------------------------------------------------------------

    @Override
    public Uni<OnboardingGet> onboardingPending(String onboardingId) {
        return onboardingGet(onboardingId)
                .flatMap(o ->
                        PENDING.name().equals(o.getStatus())
                                || OnboardingStatus.TOBEVALIDATED.name().equals(o.getStatus())
                                ? Uni.createFrom().item(o)
                                : Uni.createFrom().failure(new ResourceNotFoundException(
                                        String.format("Onboarding with id %s not found or not in PENDING status!", onboardingId))));
    }

    @Override
    public Uni<OnboardingGetResponse> onboardingGet(OnboardingGetFilters filters) {
        Document sort = queryHelper.buildSortByCreatedAtDesc();
        Map<String, Object> params = QueryUtils.createMapForOnboardingQueryParameter(filters);
        Document query = QueryUtils.buildQuery(params);
        return Uni.combine().all().unis(
                        filters.isSkipPagination()
                                ? queryHelper.runQuery(query, sort).list()
                                : queryHelper.runQuery(query, sort).page(filters.getPage(), filters.getSize()).list(),
                        queryHelper.runQuery(query, null).count())
                .asTuple()
                .onItem().transformToUni(queryHelper::constructOnboardingGetResponse);
    }

    @Override
    public Uni<OnboardingGet> onboardingGet(String onboardingId) {
        return onboardingRepository.findByIdOptional(onboardingId)
                .onItem().transformToUni(opt ->
                        opt.map(onboardingResponseFactory::toGetResponse)
                                .orElseGet(() -> Uni.createFrom().failure(
                                        new ResourceNotFoundException(
                                                String.format("Onboarding with id %s not found!", onboardingId)))));
    }

    @Override
    public Uni<OnboardingGet> onboardingGetWithUserInfo(String onboardingId) {
        return onboardingRepository.findByIdOptional(onboardingId)
                .onItem().transformToUni(opt ->
                        opt.map(Uni.createFrom()::item)
                                .orElseGet(() -> Uni.createFrom().failure(
                                        new ResourceNotFoundException(
                                                String.format("Onboarding with id %s not found!", onboardingId)))))
                .flatMap(onboarding ->
                        userRegistryHelper.toUserResponseWithUserInfo(onboarding.getUsers())
                                .flatMap(userResponses ->
                                        onboardingResponseFactory.toGetResponse(onboarding)
                                                .invoke(og -> og.setUsers(userResponses))))
                .flatMap(onboardingGet ->
                        documentService.getAttachments(onboardingId)
                                .invoke(onboardingGet::setAttachments)
                                .replaceWith(onboardingGet));
    }

    @Override
    public Uni<List<OnboardingResponse>> institutionOnboardings(String taxCode, String subunitCode,
                                                                 String origin, String originId,
                                                                 OnboardingStatus status) {
        if (!UserRegistryHelper.isPersonalFiscalCode(taxCode)) {
            return findInstitutionOnboardings(taxCode, subunitCode, origin, originId, status);
        }
        return userRegistryHelper.resolveTaxCodeForQuery(taxCode)
                .onItem().transformToUni(resolvedTaxCode -> Objects.isNull(resolvedTaxCode)
                        ? Uni.createFrom().item(List.of())
                        : findInstitutionOnboardings(resolvedTaxCode, subunitCode, origin, resolvedTaxCode, status));
    }

    private Uni<List<OnboardingResponse>> findInstitutionOnboardings(String taxCode, String subunitCode,
                                                                      String origin, String originId,
                                                                      OnboardingStatus status) {
        Map<String, Object> params = QueryUtils.createMapForInstitutionOnboardingsQueryParameter(
                taxCode, subunitCode, origin, originId, status, null);
        Document query = QueryUtils.buildQuery(params);
        return onboardingRepository.find(query).stream()
                .map(onboardingMapper::toResponse)
                .collect().asList();
    }


    @Override
    public Uni<List<OnboardingResponse>> verifyOnboarding(String taxCode, String subunitCode, String origin,
                                                           String originId, OnboardingStatus status,
                                                           String productId, InstitutionType institutionType) {
        return validationHelper.findBlockingOnboardings(
                taxCode, subunitCode, origin, originId, status, productId, institutionType);
    }

    @Override
    public Uni<Long> updateOnboarding(String onboardingId, Onboarding onboarding) {
        return onboardingRepository.findById(onboardingId)
                .onItem().transformToUni(o ->
                        Objects.isNull(o)
                                ? Uni.createFrom().failure(new InvalidRequestException(
                                        String.format("Onboarding with id %s is not present!", onboardingId)))
                                : Uni.createFrom().item(o))
                .onItem().transformToUni(current ->
                        Objects.isNull(onboarding.getStatus()) || onboarding.getStatus().equals(current.getStatus())
                                ? queryHelper.updateOnboardingValues(onboardingId, onboarding)
                                : queryHelper.overrideStatus(current,
                                        QueryUtils.createMapForOnboardingUpdate(onboarding)));
    }

    @Override
    public Uni<CheckManagerResponse> checkManager(CheckManagerRequest request) {
        CheckManagerResponse response = new CheckManagerResponse();
        UUID userId = request.getUserId();
        return queryHelper.findOnboardingsByFilters(request)
                .flatMap(onboardings -> {
                    if (CollectionUtils.isEmpty(onboardings)) {
                        log.debug("No onboarding found for checkManager request: taxCode={}", request.getTaxCode());
                        response.setResponse(false);
                        return Uni.createFrom().item(response);
                    }
                    String institutionId = onboardings.get(0).getInstitution().getId();
                    return pgHelper.isUserActiveManager(institutionId, request.getProductId(), String.valueOf(userId))
                            .map(isActive -> {
                                response.setResponse(isActive);
                                return response;
                            });
                });
    }

    @Override
    public Uni<CustomError> checkRecipientCode(String recipientCode, String originId) {
        return onboardingUtils.getUoFromRecipientCode(recipientCode)
                .onItem().transformToUni(uo -> onboardingUtils.getValidationRecipientCodeError(originId, uo));
    }

    @Override
    public Uni<OnboardingGet> retrieveOnboardingByInstitutionId(String institutionId, String productId) {
        Document query = new Document("institution.id", institutionId)
                .append("productId", productId)
                .append(STATUS, COMPLETED.name())
                .append("workflowType", new Document("$ne", CONTRACT_UPDATE.name()));
        return onboardingRepository.find(query)
                .firstResult()
                .onItem().ifNotNull().transformToUni(onboardingResponseFactory::toGetResponse)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(
                        String.format("Onboarding with institutionId=%s and productId=%s not found",
                                institutionId, productId)));
    }

    public static boolean isOnboardingExpired(LocalDateTime dateTime) {
        return OnboardingQueryHelper.isOnboardingExpired(dateTime);
    }

    // -------------------------------------------------------------------------
    // Private orchestration helpers
    // -------------------------------------------------------------------------

    private Uni<OnboardingAdmission> admitManaged(Onboarding onboarding, WorkflowType workflowType,
                                                  Consumer<OnboardingDecisionResponse> onAdmitted) {
        return admissionHelper.admit(onboarding, OnboardingChannel.MANAGED, workflowType, onAdmitted);
    }

    private static LocalDateTime expiringDate(OnboardingDecisionResponse decision) {
        int expirationDays = Objects.nonNull(decision.getExpirationDays())
                ? decision.getExpirationDays()
                : ProductConfigUtils.DEFAULT_EXPIRATION_DAYS;
        return OffsetDateTime.now(ZoneId.systemDefault()).plusDays(expirationDays).toLocalDateTime();
    }

    /**
     * Resolves the onboarding admission before starting the existing-onboarding, registry and validation checks.
     * It also resolves the parent product from the admitted product and executes the validations and onboarding
     * handling with the admitted product, avoiding an additional product-ms lookup.
     */

  private Uni<OnboardingResponse> fillUsersAndOnboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                                         List<AggregateInstitutionRequest> aggregates,
                                                         boolean isAggregatesIncrement,
                                                         UserRequesterDto userRequester,
                                                         Uni<OnboardingAdmission> admission) {
    onboarding.setCreatedAt(LocalDateTime.now());
    return admission
      .chain(admitted ->
        validationHelper.resolveParentProduct(admitted.product())
          .chain(parentProduct ->
            verifyCreation(onboarding.getInstitution(), admitted.product(), parentProduct, isAggregatesIncrement)
              .chain(() -> handleOnboarding(
                onboarding, userRequests, aggregates,
                admitted, parentProduct, userRequester))
          ));
  }

  private Uni<Void> verifyCreation(Institution institution, ProductResponse product, ProductResponse parentProduct, boolean isAggregateIncrement) {
    Uni<Void> verify = validationHelper.verifyAlreadyOnboarding(institution, parentProduct, product);
    return isAggregateIncrement ? verify.onFailure(ResourceConflictException.class).recoverWithNull() : verify;
  }

  private Uni<OnboardingResponse> handleOnboarding(Onboarding onboarding, List<UserRequest> userRequests,
                                                      List<AggregateInstitutionRequest> aggregates,
                                                      OnboardingAdmission admission, ProductResponse parentProduct,
                                                      UserRequesterDto userRequester) {
        String managerTaxCode = getManagerTaxCode(userRequests);
        return Uni.createFrom()
                .item(() -> registryResourceFactory.createAndRetrieveInstitution(onboarding, managerTaxCode))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onItem().transformToUni(rm -> admissionHelper.confirm(onboarding, admission)
                        .onItem().transformToUni(admitted -> validateAndPersistOnboarding(rm, onboarding,
                                userRequests, aggregates, admitted.decision(), parentProduct,
                                managerTaxCode, userRequester)));
    }

    private Uni<OnboardingResponse> validateAndPersistOnboarding(RegistryManager<?> rm, Onboarding onboarding,
                                                                   List<UserRequest> userRequests,
                                                                   List<AggregateInstitutionRequest> aggregates,
                                                                    OnboardingDecisionResponse decision,
                                                                    ProductResponse parentProduct,
                                                                    String managerTaxCode, UserRequesterDto userRequester) {
        ProductResponse product = decision.getProduct();
        log.info("Starting validateAndPersistOnboarding for institution: {}",
                onboarding.getInstitution().getDescription());
        return rm.isValid()
                .onItem().invoke(() -> validationHelper.validateTaxCode(onboarding.getInstitution().getTaxCode(), product))
                .onItem().transformToUni(ignored -> validationHelper.verifyAllowManagerAsDelegate(userRequests))
                .onItem().transformToUni(ignored -> validationHelper.verifySameUserManagerAndDelegate(userRequests, product))
                .onItem().transformToUni(ignored -> validationHelper.verifyRequiredRecipientCode(onboarding, product))
                .onItem().transformToUni(ignored -> userRegistryHelper.addUserRequester(userRequester, onboarding.getUserRequester()))
                .onItem().transformToUni(ignored -> rm.customValidation(product))
                .onItem().invoke(() -> onboarding.setTestEnvProductIds(product.getTestEnvProductIds()))
                .onItem().transformToUni(ignored -> validationHelper.validateAggregates(aggregates, managerTaxCode))
                .onItem().transformToUni(current ->
                        workflowAssignmentHelper.assign(onboarding, decision.getWorkflowBinding(), CommandState.READY))
                .onItem().transformToUni(current ->
                        persistenceHelper.persistOnboarding(onboarding, userRequests, product, aggregates, parentProduct))
                .onItem().call(persisted ->
                        OnboardingStatus.REQUESTING.equals(persisted.getStatus())
                                ? Uni.createFrom().voidItem()
                                : workflowCommandHelper.start(persisted, null))
                .onItem().transform(onboardingMapper::toResponse);
    }

  private Uni<OnboardingResponse> fillUsersAndOnboardingForImport(Onboarding onboarding,
                                                                  List<UserRequest> userRequests,
                                                                  List<AggregateInstitutionRequest> aggregates,
                                                                  OnboardingImportContract contract,
                                                                  UserRequesterDto userRequester,
                                                                  Uni<OnboardingAdmission> admission) {
    onboarding.setCreatedAt(LocalDateTime.now());
    return admission
      .chain(admitted -> validationHelper.resolveParentProduct(admitted.product())
        .call(parentProduct -> verifyImport(onboarding, parentProduct, admitted.product()))
        .chain(parentProduct -> handleOnboardingForImport(onboarding, userRequests, aggregates, admitted, parentProduct, contract))
        .onFailure(IncrementRequiredException.class)
        .recoverWithUni(throwable -> {
          log.info("Existing onboarding found for {} and {}, calling onboardingIncrement",
            onboarding.getInstitution().getTaxCode(), onboarding.getProductId());
          return onboardingIncrement(onboarding, userRequests, aggregates, userRequester);
        }));
  }

  private Uni<Void> verifyImport(Onboarding onboarding, ProductResponse parentProduct, ProductResponse product) {
    return validationHelper.verifyAlreadyOnboarding(onboarding.getInstitution(), parentProduct, product)
      .onFailure(ResourceConflictException.class)
      .recoverWithUni(throwable -> validationHelper.handleConflictForImport(onboarding, product).replaceWithVoid());
  }

    private Uni<OnboardingResponse> handleOnboardingForImport(Onboarding onboarding, List<UserRequest> userRequests,
                                                               List<AggregateInstitutionRequest> aggregates,
                                                               OnboardingAdmission admission,
                                                               ProductResponse parentProduct,
                                                               OnboardingImportContract contract) {
        String managerTaxCode = getManagerTaxCode(userRequests);
        return Uni.createFrom()
                .item(() -> registryResourceFactory.createAndRetrieveInstitution(onboarding, managerTaxCode))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onItem().transformToUni(rm -> admissionHelper.confirm(onboarding, admission)
                        .onItem().transformToUni(admitted -> validateAndPersistOnboardingForImport(rm, onboarding,
                                userRequests, aggregates, admitted.decision(), parentProduct, contract)));
    }

    private Uni<OnboardingResponse> validateAndPersistOnboardingForImport(RegistryManager<?> rm,
                                                                            Onboarding onboarding,
                                                                            List<UserRequest> userRequests,
                                                                            List<AggregateInstitutionRequest> aggregates,
                                                                            OnboardingDecisionResponse decision,
                                                                            ProductResponse parentProduct,
                                                                            OnboardingImportContract contract) {
        ProductResponse product = decision.getProduct();
        return rm.isValid()
                .onItem().transformToUni(ignored -> rm.customValidation(product))
                .onItem().invoke(() -> onboarding.setTestEnvProductIds(product.getTestEnvProductIds()))
                .onItem().transformToUni(ignored ->
                        workflowAssignmentHelper.assign(onboarding, decision.getWorkflowBinding(),
                                CommandState.PREPARING))
                .onItem().transformToUni(ignored ->
                        persistenceHelper.persistOnboarding(onboarding, userRequests, product, aggregates, parentProduct))
                .onItem().call(persisted ->
                        onboardingUtils.ensureSuccessfulDocumentResponse(
                                documentService.persistDocumentForImport(
                                        onboardingDocumentMapper.toRequest(persisted, product, contract)),
                                "persistDocumentForImport", persisted.getId()))
                .onItem().call(workflowCommandHelper::confirmPrepared)
                .onItem().call(persisted ->
                        workflowCommandHelper.start(persisted, TIMEOUT_ORCHESTRATION_RESPONSE))
                .onItem().transform(onboardingMapper::toResponse);
    }

    private Uni<OnboardingResponse> persistReferencedOnboarding(Onboarding onboarding,
                                                                 List<UserRequest> userRequests,
                                                                 boolean contractUpdate) {
        onboarding.setCreatedAt(LocalDateTime.now());
        return getProductByOnboarding(onboarding)
                .onItem().transformToUni(product ->
                        persistenceHelper.addReferencedOnboardingId(onboarding, true)
                                .onItem().invoke(() -> onboarding.setTestEnvProductIds(product.getTestEnvProductIds()))
                                .onItem().transformToUni(current -> contractUpdate
                                        ? validationHelper.verifySameUserManagerAndDelegate(userRequests, product)
                                                .replaceWith(current)
                                        : Uni.createFrom().item(current)
                                                .invoke(() -> validationHelper.verifyAllowManagerAsDelegate(userRequests)))
                                .onItem().transformToUni(current -> workflowAssignmentHelper.assign(onboarding))
                                .onItem().transformToUni(current ->
                                        persistenceHelper.persistOnboarding(onboarding, userRequests, product, null))
                                .onItem().call(persisted -> workflowCommandHelper.start(persisted, null))
                                .onItem().transform(onboardingMapper::toResponse));
    }

    private Uni<Onboarding> completeInternal(String onboardingId, FormItem formItem,
                                              boolean skipSignatureVerification, boolean isUsersFlow) {
        return queryHelper.retrieveOnboardingAndCheckIfExpired(onboardingId)
                .onItem().call(this::abortIfOnboardingIsFailed)
                .onItem().transformToUni(onboarding ->
                        verifyCompletionPreconditions(onboarding, isUsersFlow).replaceWith(onboarding))
                .onItem().transformToUni(onboarding ->
                        userRegistryHelper.retrieveOnboardingUserFiscalCodeList(onboarding)
                                .onItem().transformToUni(fiscalCodes ->
                                        uploadSignature(onboarding, formItem, skipSignatureVerification,
                                                isUsersFlow ? DocumentType.USER : DocumentType.INSTITUTION,
                                                fiscalCodes)
                                                .replaceWith(onboarding)))
                .onItem().transformToUni(this::triggerOrchestrationIfEnabled);
    }

    private Uni<Void> abortIfOnboardingIsFailed(Onboarding onboarding) {
        if (OnboardingStatus.FAILED.equals(onboarding.getStatus())) {
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("Onboarding with id %s is in status %s and can't be completed!",
                            onboarding.getId(),
                            OnboardingStatus.FAILED)));
        }
        return Uni.createFrom().voidItem();
    }

    private Uni<Boolean> verifyCompletionPreconditions(Onboarding onboarding, boolean isUsersFlow) {
        if (CONTRACT_UPDATE.equals(onboarding.getWorkflowType())) {
            if (!PENDING.equals(onboarding.getStatus())) {
                return Uni.createFrom().failure(
                        new InvalidRequestException(
                                String.format(
                                        ONBOARDING_NOT_PENDING.getMessage(),
                                        onboarding.getId(),
                                        onboarding.getStatus()),
                                ONBOARDING_NOT_PENDING.getCode()));
            }
            return getProductByOnboarding(onboarding)
                    .chain(product ->
                            validationHelper.verifyOnboardingNotExistForProductAndProductParent(
                                    onboarding, product.getProductId(), product.getParentId()));
        }
      return getProductByOnboarding(onboarding)
        .chain(product ->
          (isUsersFlow
            ? validationHelper.verifyOnboardingNotExistForProductAndProductParent(
            onboarding, product.getProductId(), product.getParentId())
            : validationHelper.verifyAlreadyOnboarding(onboarding.getInstitution(), product).replaceWith(Boolean.TRUE)));
    }
    private Uni<Onboarding> triggerOrchestrationIfEnabled(Onboarding onboarding) {
        return workflowCommandHelper.start(onboarding, null).replaceWith(onboarding);
    }

    private Uni<Void> uploadSignature(Onboarding onboarding, FormItem formItem, boolean skipSignatureVerification,
                                      DocumentType documentType, List<String> fiscalCodes) {
        return WorkflowCommandHelper.isRunByWorker(onboarding)
                ? uploadAndRecordSignature(onboarding, formItem, skipSignatureVerification, documentType, fiscalCodes)
                : uploadSignedContractAndUpdateDocument(onboarding, formItem, skipSignatureVerification,
                        documentType, fiscalCodes);
    }

    private Uni<Void> uploadSignedContractAndUpdateDocument(Onboarding onboarding, FormItem formItem,
                                                             boolean skipSignatureVerification,
                                                             DocumentType documentType, List<String> fiscalCodes) {
        return getProductByOnboarding(onboarding)
                .flatMap(product -> resolveNextSigningStep(onboarding.getId(), product)
                        .flatMap(nextStep -> onboardingUtils.buildUploadSignedContractRequest(
                                onboarding, skipSignatureVerification, formItem, product, documentType, fiscalCodes, nextStep)))
                .flatMap(request ->
                        onboardingUtils.ensureSuccessfulDocumentResponse(
                                documentService.uploadSignedContract(request, onboarding.getId()),
                                "uploadSignedContract", onboarding.getId()));
    }

    /**
     * Uploads a signature of an onboarding run by the worker. The signature is reserved before the upload and
     * confirmed after it: if the service stops in between, the same request or the worker can complete it.
     */
    private Uni<Void> uploadAndRecordSignature(Onboarding onboarding, FormItem formItem,
                                               boolean skipSignatureVerification,
                                               DocumentType documentType, List<String> fiscalCodes) {
        return getProductByOnboarding(onboarding)
                .flatMap(product -> findNextSigningStep(onboarding.getId())
                        .flatMap(nextStep -> workflowCommandHelper.resumeSignature(onboarding, nextStep - 1)
                                .flatMap(alreadyUploaded -> Boolean.TRUE.equals(alreadyUploaded)
                                        ? Uni.createFrom().voidItem()
                                        : verifySigningStep(onboarding.getId(), nextStep, product)
                                                .flatMap(step -> onboardingUtils.buildUploadSignedContractRequest(
                                                        onboarding, skipSignatureVerification, formItem, product,
                                                        documentType, fiscalCodes, step))
                                                .flatMap(request ->
                                                        uploadReservedSignature(onboarding, request, nextStep)))));
    }

    private Uni<Void> uploadReservedSignature(
            Onboarding onboarding, DocumentContentControllerApi.UploadSignedContractMultipartForm request,
            int signingStep) {
        return workflowCommandHelper.prepareSignature(onboarding, signingStep)
                .chain(() -> onboardingUtils.ensureSuccessfulDocumentResponse(
                                documentService.uploadSignedContract(request, onboarding.getId()),
                                "uploadSignedContract", onboarding.getId())
                        .onFailure(OnboardingServiceDefault::isRefusedByDocumentService)
                        .call(() -> releaseRefusedSignature(onboarding, signingStep)))
                .chain(() -> workflowCommandHelper.confirmPrepared(onboarding));
    }

    /** Any other failure leaves the outcome of the upload unknown: the reservation stays. */
    private static boolean isRefusedByDocumentService(Throwable failure) {
        if (failure instanceof WebApplicationException exception) {
            int status = exception.getResponse().getStatus();
            return status >= 400 && status < 500;
        }
        return failure instanceof InvalidRequestException || failure instanceof PayloadTooLargeException;
    }

    /** Checks that nothing was stored before releasing the reservation, and never hides the original failure. */
    private Uni<Void> releaseRefusedSignature(Onboarding onboarding, int signingStep) {
        return findNextSigningStep(onboarding.getId())
                .flatMap(nextStep -> nextStep <= signingStep
                        ? workflowCommandHelper.discardPrepared(onboarding)
                        : Uni.createFrom().voidItem())
                .onFailure().invoke(failure -> log.warn("Signature {} of onboarding {} still reserved: {}",
                        signingStep, onboarding.getId(), failure.getMessage()))
                .onFailure().recoverWithNull();
    }

    /**
     * Calculates the next signing step for the given onboarding by querying document-ms
     * for the latest document. Validates that the next step does not exceed the required
     * number of signatures defined in the product's signing configuration.
     *
     * @param onboardingId the onboarding ID
     * @param product      the product with signing configuration
     * @return the next signing step (1-based)
     * @throws InvalidRequestException if all required signatures have already been collected
     */
    private Uni<Integer> resolveNextSigningStep(String onboardingId, ProductResponse product) {
        return findNextSigningStep(onboardingId)
                .onItem().transformToUni(nextStep -> verifySigningStep(onboardingId, nextStep, product));
    }

    private Uni<Integer> findNextSigningStep(String onboardingId) {
        return documentService.getDocumentByOnboardingId(onboardingId)
                .onItem().transform(doc -> {
                    if (doc == null || doc.getSigningStep() == null) {
                        return 1;
                    }
                    return doc.getSigningStep() + 1;
                })
                .onFailure(WebApplicationException.class)
                .recoverWithUni(ex -> ((WebApplicationException) ex).getResponse().getStatus() == 404
                        ? Uni.createFrom().item(1)
                        : Uni.createFrom().failure(ex));
    }

    private Uni<Integer> verifySigningStep(String onboardingId, int nextStep, ProductResponse product) {
        int requiredSignatures = resolveRequiredSignatures(product);
        if (nextStep > requiredSignatures) {
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("All required signatures already collected for onboarding %s " +
                            "(nextStep=%d, requiredSignatures=%d)", onboardingId, nextStep, requiredSignatures)));
        }
        log.info("resolveNextSigningStep for onboardingId={}: nextStep={}, requiredSignatures={}",
                onboardingId, nextStep, requiredSignatures);
        return Uni.createFrom().item(nextStep);
    }

    private int resolveRequiredSignatures(ProductResponse product) {
        if (product.getSigningConfiguration() != null) {
            return product.getSigningConfiguration().getRequiredSignatures();
        }
        return 1;
    }

    public Uni<ProductResponse> getProductByOnboarding(Onboarding onboarding) {
        return productService.getValidProduct(onboarding.getProductId(), onboarding.getTenantId())
                .onFailure().transform(ex -> new OnboardingNotAllowedException(
                        String.format(UNABLE_TO_COMPLETE_THE_ONBOARDING_FOR_INSTITUTION_FOR_PRODUCT_DISMISSED.getMessage(),
                                onboarding.getInstitution().getTaxCode(), onboarding.getProductId()),
                        DEFAULT_ERROR.getCode()));
    }

    private String getManagerTaxCode(List<UserRequest> userRequests) {
        if (Objects.isNull(userRequests)) return null;
        return userRequests.stream()
                .filter(u -> u.getRole().equals(PartyRole.MANAGER))
                .map(UserRequest::getTaxCode)
                .findFirst().orElse(null);
    }

    private Uni<Onboarding> validateOnboardingForDeletion(Onboarding onboarding, String onboardingId) {
        if (!COMPLETED.equals(onboarding.getStatus())) {
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("Onboarding with id %s can only be deleted if status is COMPLETED, current status: %s",
                            onboardingId, onboarding.getStatus())));
        }
        return Uni.createFrom().item(onboarding);
    }

    private Uni<Onboarding> validateUserRoleForDeletion(Onboarding onboarding, String userId) {
        boolean hasDelegate = onboarding.getUsers().stream()
                .anyMatch(u -> u.getId().equals(userId) && PartyRole.DELEGATE.equals(u.getRole()));
        boolean hasManager = onboarding.getUsers().stream()
                .anyMatch(u -> u.getId().equals(userId) && PartyRole.MANAGER.equals(u.getRole()));

        if (hasDelegate) {
            return Uni.createFrom().item(onboarding);
        } else if (hasManager) {
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("User with id %s has role MANAGER and cannot be deleted. Only DELEGATE role is allowed for deletion.", userId)));
        } else {
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("User with id %s not found in onboarding with id %s", userId, onboarding.getId())));
        }
    }

    private Uni<LocalDateTime> computeExpiry(String productId, String tenantId) {
        Uni<Integer> expirationDaysUni = Objects.isNull(tenantId)
                ? productService.getProductExpirationDays(productId)
                : productService.getProductExpirationDays(productId, tenantId);
        return expirationDaysUni
                .onItem().transform(expirationDays -> OffsetDateTime.now(ZoneId.systemDefault())
                        .plusDays(expirationDays)
                        .toLocalDateTime());
    }

    // -------------------------------------------------------------------------
    // Document gate — idempotent trigger for FOR_APPROVE flow
    // -------------------------------------------------------------------------

    @Override
    public Uni<Void> triggerDocumentGate(String onboardingId) {
        log.info("triggerDocumentGate called for onboardingId={}", onboardingId);
        return onboardingRepository.findById(onboardingId)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(
                        String.format("Onboarding with id %s not found", onboardingId)))
                .onItem().transformToUni(onboarding -> {
                    // Idempotent: if already past REQUESTING status, do nothing
                    if (!OnboardingStatus.REQUESTING.equals(onboarding.getStatus())) {
                        log.info("triggerDocumentGate: onboarding {} is in status {}, skipping (idempotent)",
                                onboardingId, onboarding.getStatus());
                        return Uni.createFrom().voidItem();
                    }
                    return verifyMandatoryDocumentsAndAdvance(onboarding);
                });
    }

    private Uni<Void> verifyMandatoryDocumentsAndAdvance(Onboarding onboarding) {
        if (!hasRequiredContext(onboarding)) {
            log.warn("triggerDocumentGate: missing institutionType or origin for onboarding {}", onboarding.getId());
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("Missing institutionType or origin for onboarding %s: cannot evaluate document gate",
                            onboarding.getId())));
        }

        return fetchMandatoryDocIds(onboarding)
                .onItem().transformToUni(mandatoryDocIds -> {
                    if (mandatoryDocIds.isEmpty()) {
                        log.warn("triggerDocumentGate: no mandatory documents configured for onboarding {}", onboarding.getId());
                        return Uni.createFrom().failure(new InvalidRequestException(
                                String.format("No mandatory documents configured for onboarding %s: document gate is not applicable for this context",
                                        onboarding.getId())));
                    }
                    return fetchPresentAttachments(onboarding)
                            .onItem().transformToUni(presentAttachments ->
                                    evaluateAndAdvance(onboarding, mandatoryDocIds, presentAttachments));
                })
                .onFailure(WebApplicationException.class)
                .recoverWithUni(ex -> {
                    int status = ((WebApplicationException) ex).getResponse().getStatus();
                    if (status == 404) {
                        log.warn("triggerDocumentGate: product-ms returned 404 for onboarding {}, no required documents configured",
                                onboarding.getId());
                        return Uni.createFrom().failure(new InvalidRequestException(
                                String.format("No required documents configuration found on product-ms for onboarding %s",
                                        onboarding.getId())));
                    }
                    return Uni.createFrom().failure(ex);
                });
    }

    private Uni<List<String>> fetchPresentAttachments(Onboarding onboarding) {
        return documentService.getAttachments(onboarding.getId())
                .onFailure(WebApplicationException.class)
                .recoverWithUni(ex -> {
                    int status = ((WebApplicationException) ex).getResponse().getStatus();
                    if (status == 404) {
                        log.warn("triggerDocumentGate: no attachments found for onboarding {}", onboarding.getId());
                        return Uni.createFrom().failure(new InvalidRequestException(
                                String.format("No documents have been uploaded yet for onboarding %s",
                                        onboarding.getId())));
                    }
                    return Uni.createFrom().failure(ex);
                });
    }

    private Uni<Void> evaluateAndAdvance(Onboarding onboarding, List<String> mandatoryDocIds,
                                          List<String> presentAttachments) {
        Set<String> presentSet = presentAttachments != null
                ? presentAttachments.stream()
                        .filter(Objects::nonNull)
                        .map(this::stripFileExtension)
                        .collect(Collectors.toSet())
                : Set.of();
        List<String> missingDocs = mandatoryDocIds.stream()
                .filter(docId -> !presentSet.contains(stripFileExtension(docId)))
                .toList();

        if (missingDocs.isEmpty()) {
            log.info("triggerDocumentGate: all {} mandatory documents present for onboarding {}, set OnboardingStatus to REQUEST and triggering orchestration",
                    mandatoryDocIds.size(), onboarding.getId());
            if (WorkflowCommandHelper.isRunByWorker(onboarding)) {
                return workflowCommandHelper.recordSubmission(onboarding)
                        .chain(() -> workflowCommandHelper.start(onboarding, null));
            }
            onboarding.setStatus(OnboardingStatus.REQUEST);
            Map<String, Object> params = Map.of(
              STATUS, OnboardingStatus.REQUEST.name(),
                    UPDATED_AT, LocalDateTime.now());
            return queryHelper.updateOnboardingStatus(onboarding.getId(), params)
                    .onItem().transformToUni(ignore -> triggerOrchestrationIfEnabled(onboarding).replaceWithVoid());
        }

        log.warn("triggerDocumentGate: mandatory documents incomplete for onboarding {} (missing={})",
                onboarding.getId(), missingDocs);
        return Uni.createFrom().failure(new InvalidRequestException(
                String.format("Missing mandatory documents for onboarding %s: %s",
                        onboarding.getId(), missingDocs)));
    }

    /**
     * Removes the file extension from the given name (e.g. "statuto.pdf" -> "statuto").
     * If the name has no extension, is null, or starts with a dot, it is returned unchanged.
     */
    private String stripFileExtension(String name) {
        if (name == null) {
            return null;
        }
        int lastDot = name.lastIndexOf('.');
        int lastSep = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (lastDot <= lastSep + 1) {
            // no dot, or dot belongs to a leading segment / hidden file with no extension
            return name;
        }
        return name.substring(0, lastDot);
    }

    private boolean hasRequiredContext(Onboarding onboarding) {
        return onboarding.getInstitution().getInstitutionType() != null
                && onboarding.getInstitution().getOrigin() != null;
    }

    private Uni<List<String>> fetchMandatoryDocIds(Onboarding onboarding) {
        ProductId productId;
        try {
            productId = ProductId.fromValue(onboarding.getProductId());
        } catch (IllegalArgumentException e) {
            log.info("triggerDocumentGate: unknown productId {} for onboarding {}, skipping gate",
                    onboarding.getProductId(), onboarding.getId());
            return Uni.createFrom().failure(new InvalidRequestException(
                    String.format("Unknown productId %s for onboarding %s", onboarding.getProductId(), onboarding.getId())));
        }

        var instType = org.openapi.quarkus.product_json.model.InstitutionType
                .valueOf(onboarding.getInstitution().getInstitutionType().name());
        var originEnum = org.openapi.quarkus.product_json.model.Origin
                .valueOf(onboarding.getInstitution().getOrigin().name());

        Uni<List<RequiredDocumentResponse>> requiredDocuments = Objects.isNull(onboarding.getTenantId())
                ? productService.getRequiredDocuments(productId, instType, originEnum)
                : productService.getRequiredDocuments(productId, instType, originEnum, onboarding.getTenantId());
        return requiredDocuments
                .onFailure(ResourceNotFoundException.class)
                .transform(ex -> {
                    log.warn("triggerDocumentGate: product-ms returned 404 for onboarding {}, no required documents configured",
                            onboarding.getId());
                    return new InvalidRequestException(
                            String.format("No required documents configuration found on product-ms for onboarding %s",
                                    onboarding.getId()));
                })
                .onItem().transform(docs -> docs.stream()
                        .filter(doc -> Boolean.TRUE.equals(doc.getRequired()))
                        .map(RequiredDocumentResponse::getId)
                        .toList());
    }

}
