package it.pagopa.selfcare.onboarding.service;

import static it.pagopa.selfcare.onboarding.common.InstitutionType.PA;
import static it.pagopa.selfcare.onboarding.common.InstitutionType.PSP;
import static it.pagopa.selfcare.onboarding.common.ProductId.*;
import static it.pagopa.selfcare.onboarding.common.WorkflowType.*;
import static it.pagopa.selfcare.onboarding.service.helper.UserRegistryHelper.USERS_FIELD_LIST;
import static it.pagopa.selfcare.onboarding.service.helper.UserRegistryHelper.USERS_FIELD_TAXCODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.openapi.quarkus.core_json.model.InstitutionProduct.StateEnum.PENDING;

import io.quarkus.mongodb.panache.common.reactive.ReactivePanacheUpdate;
import io.quarkus.mongodb.panache.reactive.ReactivePanacheQuery;
import io.quarkus.panache.mock.PanacheMock;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.mongodb.MongoTestResource;
import io.quarkus.test.vertx.RunOnVertxContext;
import io.quarkus.test.vertx.UniAsserter;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.UniAssertSubscriber;
import org.junit.jupiter.api.BeforeEach;
import it.pagopa.selfcare.onboarding.common.*;
import it.pagopa.selfcare.onboarding.constants.CustomError;
import it.pagopa.selfcare.onboarding.controller.request.*;
import it.pagopa.selfcare.onboarding.controller.response.*;
import it.pagopa.selfcare.onboarding.entity.*;
import it.pagopa.selfcare.onboarding.exception.InstitutionTypeNotAllowedException;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.OnboardingNotAllowedException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapperImpl;
import it.pagopa.selfcare.onboarding.model.FormItem;
import it.pagopa.selfcare.onboarding.model.OnboardingGetFilters;
import it.pagopa.selfcare.onboarding.service.impl.OnboardingServiceDefault;
import it.pagopa.selfcare.onboarding.service.helper.OnboardingPersistenceHelper;
import it.pagopa.selfcare.onboarding.service.profile.OnboardingTestProfile;
import it.pagopa.selfcare.onboarding.service.util.OnboardingUtils;
import it.pagopa.selfcare.tenant.TenantContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.io.File;
import java.time.LocalDateTime;
import java.util.*;
import org.apache.http.HttpStatus;
import org.bson.Document;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.reactive.ClientWebApplicationException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.openapi.quarkus.core_json.api.OnboardingApi;
import org.openapi.quarkus.document_json.api.DocumentContentControllerApi;
import org.openapi.quarkus.document_json.api.DocumentControllerApi;
import org.openapi.quarkus.onboarding_functions_json.model.OrchestrationResponse;
import org.openapi.quarkus.product_json.model.BackOfficeRole;
import org.openapi.quarkus.product_json.model.Features;
import org.openapi.quarkus.product_json.model.OriginEntry;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.RoleMapping;
import org.openapi.quarkus.product_json.model.SigningConfiguration;
import org.openapi.quarkus.party_registry_proxy_json.api.*;
import org.openapi.quarkus.party_registry_proxy_json.model.*;
import org.openapi.quarkus.user_json.model.UserInstitutionResponse;
import org.openapi.quarkus.user_registry_json.api.UserApi;
import org.openapi.quarkus.user_registry_json.model.*;

@QuarkusTest
@QuarkusTestResource(value = MongoTestResource.class, restrictToAnnotatedClass = true)
class OnboardingServiceDefaultTest {

    @Inject
    OnboardingServiceDefault onboardingService;

    @Inject
    OnboardingPersistenceHelper persistenceHelper;

    @InjectMock
    TenantContext tenantContext;

    @InjectMock
    @RestClient
    UserApi userRegistryApi;

    @InjectMock
    @RestClient
    DocumentContentControllerApi documentContentControllerApi;

    @InjectMock
    @RestClient
    DocumentControllerApi documentControllerApi;

    @InjectMock
    @RestClient
    InsuranceCompaniesApi insuranceCompaniesApi;

    @InjectMock
    ProductService productService;

    @InjectMock
    @RestClient
    AooApi aooApi;

    @InjectMock
    @RestClient
    InstitutionApi institutionRegistryProxyApi;

    @InjectMock
    @RestClient
    org.openapi.quarkus.core_json.api.InstitutionApi coreInstitutionApi;

    @InjectMock
    @RestClient
    UoApi uoApi;

    @InjectMock
    @RestClient
    InfocamerePdndApi infocamerePdndApi;

    @RestClient
    @InjectMock
    InfocamereApi infocamereApi;

    @RestClient
    @InjectMock
    NationalRegistriesApi nationalRegistriesApi;

    @InjectMock
    @RestClient
    OnboardingApi onboardingApi;

    @InjectMock
    OrchestrationService orchestrationService;

    @InjectMock
    UserService userInstitutionApi;

    @InjectMock
    @RestClient
    GeographicTaxonomiesApi geographicTaxonomiesApi;

    @InjectMock
    OnboardingUtils onboardingUtils;

    @Spy
    OnboardingMapper onboardingMapper = new OnboardingMapperImpl();

    static final UserRequest manager = UserRequest.builder()
            .name("name")
            .surname("surname")
            .taxCode("taxCode")
            .role(PartyRole.MANAGER)
            .email("email_manager")
            .build();

    static final UserRequest delegate1 = UserRequest.builder()
            .name("name_delegate_1")
            .surname("surname_delegate_2")
            .taxCode("taxCode_delegate_3")
            .role(PartyRole.DELEGATE)
            .build();

    static final UserRequest delegate2 = UserRequest.builder()
            .name("name_delegate_2")
            .surname("surname_delegate_2")
            .taxCode("taxCode_delegate_2")
            .role(PartyRole.DELEGATE)
            .build();

    static final UserRequest delegate3 = UserRequest.builder()
            .name("name_delegate_3")
            .surname("surname_delegate_3")
            .taxCode("taxCode_delegate_3")
            .role(PartyRole.DELEGATE)
            .build();


    static final UserResource managerResource;
    static final UserResource managerResourceWk;
    static final UserResource managerResourceWkSpid;

    static final String PRODUCT_ROLE_ADMIN_CODE = "admin";
    static final String PRODUCT_ROLE_ADMIN_PSP_CODE = "admin-psp";
    static final String DIGITAL_ADDRESS_FIELD = "digitalAddress";
    static final String DESCRIPTION_FIELD = "description";
    static final File testFile = new File("src/test/resources/application.properties");

    static final FormItem TEST_FORM_ITEM = FormItem.builder()
            .fileName("testFile")
            .file(testFile)
            .build();

    @Test
    void incompleteGeographicData_standardAndImportHaveNoSideEffects() {
        clearInvocations(productService, orchestrationService);

        Onboarding onboarding = new Onboarding();
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.GSP);
        institution.setOrigin(Origin.SELC);
        institution.setCity("Roma");
        institution.setCounty("RM");
        institution.setCountry("IT");
        institution.setIstatCode(null);
        onboarding.setInstitution(institution);
        onboarding.setProductId("prod-pagopa");

        onboardingService.onboarding(onboarding, List.of(), null, null)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
        verifyNoInteractions(productService, orchestrationService);

        clearInvocations(productService, orchestrationService);
        onboardingService.onboardingImport(onboarding, List.of(), null, null)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
        verifyNoInteractions(productService, orchestrationService);
    }

    static {
        managerResource = new UserResource();
        managerResource.setId(UUID.randomUUID());
        managerResource.setName(new CertifiableFieldResourceOfstring()
                .value(manager.getName())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.NONE));
        managerResource.setFamilyName(new CertifiableFieldResourceOfstring()
                .value(manager.getSurname())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.NONE));

        managerResourceWk = new UserResource();
        managerResourceWk.setId(UUID.randomUUID());
        managerResourceWk.setName(new CertifiableFieldResourceOfstring()
                .value(manager.getName())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.NONE));
        managerResourceWk.setFamilyName(new CertifiableFieldResourceOfstring()
                .value(manager.getSurname())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.NONE));

        Map<String, WorkContactResource> map = new HashMap<>();
        WorkContactResource workContactResource = new WorkContactResource();
        workContactResource.setEmail(new CertifiableFieldResourceOfstring()
                .value("mail@live.it")
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.NONE));
        map.put(UUID.randomUUID().toString(), workContactResource);
        managerResourceWk.setWorkContacts(map);

        managerResourceWkSpid = new UserResource();
        managerResourceWkSpid.setId(UUID.randomUUID());
        managerResourceWkSpid.setName(new CertifiableFieldResourceOfstring()
                .value(manager.getName())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.SPID));
        managerResourceWkSpid.setFamilyName(new CertifiableFieldResourceOfstring()
                .value(manager.getSurname())
                .certification(CertifiableFieldResourceOfstring.CertificationEnum.SPID));
        managerResourceWkSpid.setWorkContacts(map);
    }

    @BeforeEach
    void setupDefaultMocks() {
        setRequiredDocumentsTenants(Optional.empty());
        when(tenantContext.requiredTenantId()).thenReturn("AR");
        when(tenantContext.getTenantId()).thenReturn("AR");
        when(tenantContext.isInitialized()).thenReturn(true);
        doAnswer(invocation -> productMsDecision(invocation.getArgument(0), invocation.getArgument(1)))
                .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        doAnswer(invocation -> productService.getValidProduct(invocation.<String>getArgument(0)))
                .when(productService).getValidProduct(anyString(), nullable(String.class));
        doAnswer(invocation -> productService.getProductExpirationDays(invocation.<String>getArgument(0)))
                .when(productService).getProductExpirationDays(anyString(), nullable(String.class));
        when(productService.getRequiredDocuments(any(), any(), any(), nullable(String.class))).thenAnswer(invocation ->
                productService.getRequiredDocuments(invocation.getArgument(0), invocation.getArgument(1),
                        invocation.getArgument(2)));
    }

    /**
     * Emulates the product-ms onboarding decision from the per-test stubs: the product is the valid product,
     * the workflow is the imposed one or the one resolved with the product-ms priorities, and every pair is
     * admitted. Tests about denied decisions stub {@code getOnboardingDecision} explicitly.
     */
    private Uni<org.openapi.quarkus.product_json.model.OnboardingDecisionResponse> productMsDecision(
            String productId, org.openapi.quarkus.product_json.model.OnboardingDecisionRequest request) {
        Uni<ProductResponse> product = Objects.requireNonNullElse(productService.getValidProduct(productId),
                Uni.createFrom().item(new ProductResponse().id(productId)));
        Uni<Integer> expiration = Objects.requireNonNullElse(productService.getProductExpirationDays(productId),
                Uni.createFrom().nullItem());
        return product.flatMap(validProduct -> expiration.map(days ->
                new org.openapi.quarkus.product_json.model.OnboardingDecisionResponse()
                        .allowed(true)
                        .product(validProduct)
                        .expirationDays(days)
                        .workflowType(Objects.requireNonNullElseGet(request.getWorkflowType(),
                                () -> productMsWorkflow(validProduct, request)))));
    }

    private static org.openapi.quarkus.product_json.model.WorkflowType productMsWorkflow(
            ProductResponse product, org.openapi.quarkus.product_json.model.OnboardingDecisionRequest request) {
        if (request.getInstitutionType() == org.openapi.quarkus.product_json.model.InstitutionType.PT) {
            return org.openapi.quarkus.product_json.model.WorkflowType.FOR_APPROVE_PT;
        }
        if (Boolean.TRUE.equals(request.getAggregator())) {
            return org.openapi.quarkus.product_json.model.WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR;
        }
        if (Objects.nonNull(product.getSigningConfiguration())
                && Objects.nonNull(product.getSigningConfiguration().getRequiredSignatures())
                && product.getSigningConfiguration().getRequiredSignatures() > 1) {
            return org.openapi.quarkus.product_json.model.WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE;
        }
        if (Objects.nonNull(product.getParentId())) {
            return org.openapi.quarkus.product_json.model.WorkflowType.CONTRACT_REGISTRATION;
        }
        return request.getOrigin() == org.openapi.quarkus.product_json.model.Origin.SELC
                ? org.openapi.quarkus.product_json.model.WorkflowType.FOR_APPROVE
                : org.openapi.quarkus.product_json.model.WorkflowType.CONTRACT_REGISTRATION;
    }

    @Test
    @RunOnVertxContext
    void onboarding_throwExceptionIfProductIsNotValid(UniAsserter asserter) {
        Onboarding onboardingRequest = createDummyOnboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> {
            doReturn(Uni.createFrom().failure(new ResourceNotFoundException("Product not found")))
                    .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        });

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null),
                OnboardingNotAllowedException.class);
        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class, never()).persist(any(Onboarding.class), any());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingPa_throwExceptionIfProductAlreadyOnboarded(UniAsserter asserter) {
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        onboardingRequest.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(onboardingRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotEmpty(asserter);

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), ResourceConflictException.class);
        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
            List<Document> conditions = queryConditions(queryCaptor.getValue());
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.origin"));
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.originId"));
            assertThat(queryCondition(queryCaptor.getValue(), "institution.taxCode"))
                    .containsEntry("institution.taxCode", "taxCode");
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingIncrement_Ok(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = new Onboarding();
        onboardingRequest.setIsAggregator(true);
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("productId");
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setOriginId("originId");
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboardingRequest.setInstitution(institutionBaseRequest);
        Billing billing = new Billing();
        billing.setRecipientCode("recCode");
        onboardingRequest.setBilling(billing);
        onboardingRequest.setUserRequester(userRequester);

        AggregateInstitution aggregateInstitution = new AggregateInstitution();
        aggregateInstitution.setDescription("test");
        onboardingRequest.setAggregates(List.of(aggregateInstitution));

        AggregateInstitutionRequest aggregateInstitutionRequest = new AggregateInstitutionRequest();
        aggregateInstitutionRequest.setDescription("test");
        aggregateInstitutionRequest.setTaxCode("taxCode");

        mockSimpleProductValidAssert(onboardingRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotEmpty(asserter);

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));


        UOResource uoResource = new UOResource();
        uoResource.setCodiceFiscaleSfe("codSfe");
        uoResource.setCodiceIpa("originId");
        when(uoApi.findByUnicodeUsingGET1("recCode", null)).thenReturn(Uni.createFrom().item(uoResource));

        managerResource.setId(UUID.fromString("9456d91f-ef53-4f89-8330-7f9a195d5d1e"));

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any()))
                    .thenReturn(Uni.createFrom().item(managerResource));
        });
        OnboardingResponse onboardingResponse = getOnboardingResponse();

        Uni<OnboardingResponse> response = onboardingService.onboardingIncrement(onboardingRequest, users, List.of(aggregateInstitutionRequest), userRequesterDto);

        // Confronta con AssertJ ignorando `createdAt`
        asserter.execute(() -> response.subscribe().with(actualResponse -> assertThat(actualResponse)
                .usingRecursiveComparison()
                .ignoringFields("createdAt")
                .isEqualTo(onboardingResponse)));
    }

    private static OnboardingResponse getOnboardingResponse() {
        OnboardingResponse onboardingResponse = new OnboardingResponse();
        onboardingResponse.setWorkflowType(INCREMENT_REGISTRATION_AGGREGATOR.toString());
        onboardingResponse.setProductId("productId");
        InstitutionResponse institution = new InstitutionResponse();
        institution.setInstitutionType("PA");
        institution.setOriginId("originId");
        institution.setTaxCode("taxCode");
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setOrigin(Origin.IPA);
        onboardingResponse.setInstitution(institution);

        UserOnboardingResponse userOnboardingResponse = new UserOnboardingResponse();
        userOnboardingResponse.setId("9456d91f-ef53-4f89-8330-7f9a195d5d1e");
        userOnboardingResponse.setRole(PartyRole.MANAGER);
        userOnboardingResponse.setProductRole("admin");
        onboardingResponse.setUsers(List.of(userOnboardingResponse));

        BillingResponse billingResponse = new BillingResponse();
        billingResponse.setRecipientCode("recCode");
        onboardingResponse.setBilling(billingResponse);

        onboardingResponse.setStatus(PENDING.toString());
        onboardingResponse.setIsAggregator(true);
        return onboardingResponse;
    }


    @Test
    @RunOnVertxContext
    void onboardingIncrement_throwExceptionIfProductNotOnboarded(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("productId");
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        onboardingRequest.setInstitution(institutionBaseRequest);
        onboardingRequest.setUserRequester(userRequester);

        AggregateInstitution aggregateInstitution = new AggregateInstitution();
        aggregateInstitution.setDescription("test");
        onboardingRequest.setAggregates(List.of(aggregateInstitution));

        AggregateInstitutionRequest aggregateInstitutionRequest = new AggregateInstitutionRequest();
        aggregateInstitutionRequest.setDescription("test");
        aggregateInstitutionRequest.setTaxCode("taxCode");

        mockSimpleProductValidAssert(onboardingRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceFiscaleSfe("codSfe");
        uoResource.setCodiceIpa("originId");
        when(uoApi.findByUnicodeUsingGET1(any(), any())).thenReturn(Uni.createFrom().item(uoResource));

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);

        Onboarding onboarding1 = createDummyOnboarding();

        Mockito.doAnswer(invocation -> Multi.createFrom().items(onboarding1))
                .when(query)
                .stream();

        when(Onboarding.find(any())).thenReturn(query);
        when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));
        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertFailedWith(() -> onboardingService.onboardingIncrement(onboardingRequest,
                users, List.of(aggregateInstitutionRequest), userRequesterDto), InvalidRequestException.class);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class), any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_throwExceptionIfProductIsNotDelegable(UniAsserter asserter) {
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("prod-pagopa");
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PT);
        withGeographicData(institutionBaseRequest);
        onboardingRequest.setInstitution(institutionBaseRequest);

        ProductResponse productResource = new ProductResponse().productId(onboardingRequest.getProductId())
                .institutionOrigins(originsOf(org.openapi.quarkus.product_json.model.InstitutionType.PT))
                .features(new Features().enabled(false).delegable(false)).roleMappings(List.of());
        asserter.execute(() -> stubProduct(productResource));

        mockVerifyOnboardingNotFound();

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), OnboardingNotAllowedException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_throwExceptionIfProductRoleIsNotValid(UniAsserter asserter) {
        Onboarding onboardingRequest = createDummyOnboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("prod-pn");
        onboardingRequest.getInstitution().setInstitutionType(InstitutionType.PG);

        ProductResponse productResource = new ProductResponse().productId(onboardingRequest.getProductId())
                .institutionOrigins(originsOf(org.openapi.quarkus.product_json.model.InstitutionType.PG))
                .features(new Features().enabled(false)).roleMappings(List.of());
        asserter.execute(() -> stubProduct(productResource));

        mockVerifyOnboardingNotFound();
        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.searchUsingPOST(any(), any()))
                .thenReturn(Uni.createFrom().item(managerResource)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), OnboardingNotAllowedException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingPa_throwExceptionIfProductParentRoleIsNotValid(UniAsserter asserter) {
        Onboarding onboardingRequest = createDummyOnboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());

        ProductResponse productResource = createDummyProduct(onboardingRequest.getProductId(), true, false, true);
        ProductResponse productParent = new ProductResponse().productId(productResource.getParentId())
                .features(new Features().enabled(false)).roleMappings(List.of());
        asserter.execute(() -> {
            stubProduct(productResource);
            stubProduct(productParent);
        });

        mockVerifyOnboardingNotFound();
        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.searchUsingPOST(any(), any()))
                .thenReturn(Uni.createFrom().item(managerResource)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), OnboardingNotAllowedException.class);
    }


    @Test
    @RunOnVertxContext
    void onboarding_shouldThrowExceptionIfRoleNotValid(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingDefaultRequest = new Onboarding();
        Institution institution = dummyInstitution();
        institution.setOrigin(Origin.IVASS);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboardingDefaultRequest.setInstitution(institution);
        onboardingDefaultRequest.setProductId(PROD_INTEROP.getValue());
        onboardingDefaultRequest.setUserRequester(userRequester);

        List<UserRequest> users = List.of(UserRequest.builder()
                .taxCode("taxCode")
                .role(PartyRole.OPERATOR)
                .build());

        mockSimpleProductValidAssert(onboardingDefaultRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();
        mockPersistOnboarding(asserter);

        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));
        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingDefaultRequest, users, null, userRequesterDto),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_Aoo(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.AOO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription("TEST");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        AOOResource aooResource = new AOOResource();
        aooResource.setDenominazioneEnte("TEST");
        aooResource.setDenominazioneAoo("TEST");
        aooResource.setMail1(DIGITAL_ADDRESS_FIELD);
        asserter.execute(() -> when(aooApi.findByUnicodeUsingGET(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().item(aooResource)));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_AooNotFound(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.AOO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        request.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        AOOResource aooResource = new AOOResource();
        aooResource.setDenominazioneEnte("TEST");
        WebApplicationException exception = mock(WebApplicationException.class);
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(404);
        when(exception.getResponse()).thenReturn(response);
        UOResource uoResource = new UOResource();
        uoResource.setDenominazioneEnte("TEST");
        asserter.execute(() -> when(uoApi.findByUnicodeUsingGET1(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().item(uoResource)));
        asserter.execute(() -> when(aooApi.findByUnicodeUsingGET(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().failure(exception)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null), ResourceNotFoundException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_AooException(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.AOO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        request.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        AOOResource aooResource = new AOOResource();
        aooResource.setDenominazioneEnte("TEST");
        WebApplicationException exception = mock(WebApplicationException.class);
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(500);
        when(exception.getResponse()).thenReturn(response);

        UOResource uoResource = new UOResource();
        uoResource.setDenominazioneEnte("TEST");
        asserter.execute(() -> when(uoApi.findByUnicodeUsingGET1(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().item(uoResource)));

        asserter.execute(() -> when(aooApi.findByUnicodeUsingGET(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().failure(exception)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null), WebApplicationException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_Uo(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.UO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription("TEST");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setDenominazioneEnte("TEST");
        uoResource.setMail1(DIGITAL_ADDRESS_FIELD);
        uoResource.setDescrizioneUo("TEST");
        asserter.execute(() -> when(uoApi.findByUnicodeUsingGET1(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().item(uoResource)));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_UoNotFound(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.UO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        institutionBaseRequest.setDigitalAddress("mail@pec.it");
        request.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        ResourceNotFoundException resourceNotFoundException = new ResourceNotFoundException("Resource not found");

        UOResource uoResource = new UOResource();
        uoResource.setDenominazioneEnte("TEST");
        uoResource.setCodiceFiscaleEnte("taxCode");
        uoResource.setMail1("mail@pec.it");
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(new InstitutionResource()));
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        asserter.execute(() -> when(uoApi.findByUnicodeUsingGET1(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().failure(resourceNotFoundException)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null), ResourceNotFoundException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_addParentDescriptionForAooOrUo_UoException(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setSubunitType(InstitutionPaSubunitType.UO);
        institutionBaseRequest.setSubunitCode("SubunitCode");
        request.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        WebApplicationException exception = mock(WebApplicationException.class);
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(500);
        when(exception.getResponse()).thenReturn(response);

        UOResource uoResource = new UOResource();
        uoResource.setDenominazioneEnte("TEST");
        asserter.execute(() -> when(uoApi.findByUnicodeUsingGET1(institutionBaseRequest.getSubunitCode(), null))
                .thenReturn(Uni.createFrom().failure(exception)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null), WebApplicationException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingPa_allowedPricingPlan(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_IO_PREMIUM.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDescription("TEST");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setOrigin(Origin.IPA);
        request.setInstitution(institutionBaseRequest);
        request.setPricingPlan("C0");
        request.setUserRequester(userRequester);
        Billing billing = new Billing();
        billing.setRecipientCode("recCode");
        request.setBilling(billing);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceFiscaleSfe("codSfe");
        uoResource.setCodiceIpa("originId");
        when(uoApi.findByUnicodeUsingGET1("recCode", null)).thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDescription("TEST");
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingPa_notAllowedPricingPlan(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_IO_PREMIUM.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDescription("TEST");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setOrigin(Origin.IPA);
        request.setInstitution(institutionBaseRequest);
        request.setPricingPlan("C1");
        request.setUserRequester(userRequester);
        Billing billing = new Billing();
        billing.setRecipientCode("recCode");
        request.setBilling(billing);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceFiscaleSfe("codSfe");
        uoResource.setCodiceIpa("originId");
        when(uoApi.findByUnicodeUsingGET1("recCode", null)).thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDescription("TEST");
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, userRequesterDto), InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_notAllowedInstitutionType(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_DASHBOARD_PSP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDescription("TEST");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setOrigin(Origin.IPA);
        request.setInstitution(institutionBaseRequest);
        request.setPricingPlan("C1");
        Billing billing = new Billing();
        billing.setRecipientCode("recCode");
        request.setBilling(billing);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceFiscaleSfe("codSfe");
        uoResource.setCodiceIpa("originId");
        when(uoApi.findByUnicodeUsingGET1("recCode", null)).thenReturn(Uni.createFrom().item(uoResource));
        stubDeniedDecision(asserter, org.openapi.quarkus.product_json.model.OnboardingDecisionReason.INSTITUTION_TYPE_NOT_ALLOWED);

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null),
                InstitutionTypeNotAllowedException.class);
        asserter.execute(() -> {
            verifyNoInteractions(institutionRegistryProxyApi);
            PanacheMock.verify(Onboarding.class, never()).persist(any(Onboarding.class), any());
        });
    }

    private void stubDeniedDecision(UniAsserter asserter,
                                    org.openapi.quarkus.product_json.model.OnboardingDecisionReason reason) {
        asserter.execute(() -> {
            doReturn(Uni.createFrom().item(
                    new org.openapi.quarkus.product_json.model.OnboardingDecisionResponse()
                            .allowed(false).reason(reason).message("denied by product-ms")))
                    .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        });
    }

    void mockSimpleSearchPOSTAndPersist(UniAsserter asserter) {

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));

        asserter.execute(() -> when(userRegistryApi.searchUsingPOST(any(), any()))
                .thenReturn(Uni.createFrom().item(managerResource)));

        asserter.execute(() -> when(Onboarding.persistOrUpdate(any(List.class)))
                .thenAnswer(arg -> {
                    List<Onboarding> onboardings = (List<Onboarding>) arg.getArguments()[0];
                    onboardings.get(0).setId(UUID.randomUUID().toString());
                    return Uni.createFrom().nullItem();
                }));

        asserter.execute(() -> when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse())));
    }

    @Test
    @RunOnVertxContext
    void onboarding_PRV_PagoPA(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_PAGOPA.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setAtecoCodes(List.of("01.11.00"));
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");
        pdndBusinessResource.setAtecoCodes(List.of("01.11.00"));

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_PRV(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setAtecoCodes(List.of("01.11.00"));
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");
        pdndBusinessResource.setAtecoCodes(List.of("01.11.00"));

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();


        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_PRV_soleTrader(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_IDPAY_MERCHANT.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setAtecoCodes(List.of("01.11.00"));
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");
        pdndBusinessResource.setAtecoCodes(List.of("01.11.00"));

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_SELC_WorkflowType_CONFIRMATION(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_PAGOPA.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.GSP);
        institutionBaseRequest.setTaxCode("taxCode");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        request.setAdditionalInformations(generateAdditionalInformations());

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });


        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        // onboardingCompletion will set the workflowType to CONFIRMATION, which is allowed for GSP
        asserter.assertThat(() -> onboardingService.onboardingCompletion(request, users, userRequesterDto), Assertions::assertNotNull);
    }

    /*@Test
    @RunOnVertxContext
    void onboarding_PRV_Bad_Request(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("nome");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        request.setInstitution(institutionBaseRequest);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");

        asserter.execute(() -> when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(pdndBusinessResource)));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null), InvalidRequestException.class);

    }*/

    /*@Test
    @RunOnVertxContext
    void onboarding_PRV_Bad_Request_Pec(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDigitalAddress("wrong-pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        request.setInstitution(institutionBaseRequest);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null), InvalidRequestException.class);

    }*/

    @Test
    @RunOnVertxContext
    void onboarding_PRV_Institution_Not_Found(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("wrong-pec");
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        request.setInstitution(institutionBaseRequest);
        List<AggregateInstitution> aggregates = new ArrayList<>();
        AggregateInstitution institution = new AggregateInstitution();
        aggregates.add(institution);
        request.setAggregates(aggregates);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        ClientWebApplicationException exception = new ClientWebApplicationException(HttpStatus.SC_NOT_FOUND);
        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().failure(exception));

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, null), ResourceNotFoundException.class);

    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_Aggregator(UniAsserter asserter) {
        UserRequest managerUser = UserRequest.builder()
                .name("name")
                .taxCode("taxCode")
                .role(PartyRole.MANAGER)
                .build();

        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        request.setIsAggregator(Boolean.TRUE);
        List<UserRequest> users = List.of(managerUser);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        List<AggregateInstitution> aggregates = new ArrayList<>();
        AggregateInstitution institution = new AggregateInstitution();
        aggregates.add(institution);
        request.setAggregates(aggregates);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_Aggregator_WithUsers(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        UserRequest managerUser = UserRequest.builder()
                .name("name")
                .taxCode("taxCode")
                .role(PartyRole.MANAGER)
                .build();

        Onboarding request = new Onboarding();
        request.setIsAggregator(Boolean.TRUE);
        request.setProductId(PROD_INTEROP.getValue());

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);
        AggregateInstitution aggregateInstitution = new AggregateInstitution();
        aggregateInstitution.setTaxCode("taxCode");

        AggregateInstitutionRequest aggregateInstitutionRequest = new AggregateInstitutionRequest();
        aggregateInstitutionRequest.setTaxCode("taxCode");
        aggregateInstitutionRequest.setUsers(List.of(managerUser));

        List<AggregateInstitution> aggregates = new ArrayList<>();
        aggregates.add(aggregateInstitution);
        request.setAggregates(aggregates);

        List<UserRequest> users = List.of(managerUser);

        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, List.of(aggregateInstitutionRequest), userRequesterDto), Assertions::assertNotNull);

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingSa_whenUserFoundedAndWillNotUpdate(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IVASS);
        institutionBaseRequest.setInstitutionType(InstitutionType.AS);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        onboardingRequest.setInstitution(institutionBaseRequest);
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboardingRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));
        when(userRegistryApi.findByIdUsingGET(any(), any())).thenReturn(Uni.createFrom().item(managerResourceWk));

        asserter.assertThat(() -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }


    ProductResponse mockSimpleProductValidAssert(String productId, boolean hasParent, UniAsserter asserter, boolean allowIndividualOnboarding, boolean allowCompanyOnboarding) {
        ProductResponse productResource = createDummyProduct(productId, hasParent, allowIndividualOnboarding, allowCompanyOnboarding);
        asserter.execute(() -> {
            if (hasParent) {
                stubProduct(new ProductResponse().productId(productResource.getParentId())
                        .features(new Features().enabled(true))
                        .roleMappings(List.of(onboardingRole(PartyRole.MANAGER, PRODUCT_ROLE_ADMIN_CODE))));
            }
            stubProduct(productResource);
        });
        return productResource;
    }

    private void stubProduct(ProductResponse product) {
        when(productService.getValidProduct(product.getProductId())).thenReturn(Uni.createFrom().item(product));
        when(productService.getProductExpirationDays(product.getProductId())).thenReturn(Uni.createFrom().item(30));
    }

    private RoleMapping onboardingRole(PartyRole role, String backOfficeRole) {
        return new RoleMapping().role(role.name()).phasesAdditionAllowed(List.of("onboarding"))
                .backOfficeRoles(List.of(new BackOfficeRole().code(backOfficeRole)));
    }

    private static List<OriginEntry> originsOf(org.openapi.quarkus.product_json.model.InstitutionType... types) {
        return Arrays.stream(types)
                .flatMap(t -> Arrays.stream(org.openapi.quarkus.product_json.model.Origin.values())
                        .map(o -> new OriginEntry().institutionType(t).origin(o)))
                .toList();
    }

    ProductResponse createDummyProduct(String productId, boolean hasParent,
                                      boolean allowIndividualOnboarding,
                                      boolean allowCompanyOnboarding) {
        ProductResponse productResource = new ProductResponse().productId(productId).title("title")
                .features(new Features().allowIndividualOnboarding(allowIndividualOnboarding)
                        .allowCompanyOnboarding(allowCompanyOnboarding).enabled(true).delegable(false))
                .roleMappings(List.of(
                        onboardingRole(PartyRole.MANAGER, PRODUCT_ROLE_ADMIN_CODE),
                        onboardingRole(PartyRole.DELEGATE, PRODUCT_ROLE_ADMIN_CODE),
                        onboardingRole(PartyRole.MANAGER, PRODUCT_ROLE_ADMIN_PSP_CODE)
                                .institutionType(org.openapi.quarkus.product_json.model.InstitutionType.PSP)));

        productResource.setInstitutionOrigins(PROD_DASHBOARD_PSP.getValue().equals(productId)
                ? originsOf(org.openapi.quarkus.product_json.model.InstitutionType.PSP)
                : originsOf(org.openapi.quarkus.product_json.model.InstitutionType.values()));

        if (hasParent) {
            productResource.setParentId("productParentId");
        }

        return productResource;
    }


    @Test
    @RunOnVertxContext
    void onboardingPsp_whenUserFoundedAndWillNotUpdate(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = createDummyOnboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        onboardingRequest.getInstitution().setOrigin(Origin.SELC);
        onboardingRequest.getInstitution().setInstitutionType(PSP);
        withGeographicData(onboardingRequest.getInstitution());
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboardingRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(any(), any()))
                        .thenReturn(Uni.createFrom().item(managerResourceWk)));

        asserter.assertThat(() -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingPsp_whenUserFoundedAndWillNotUpdateAndProductHasParent(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("prod-pagopa");
        Institution institutionPspRequest = new Institution();
        institutionPspRequest.setOrigin(Origin.SELC);
        institutionPspRequest.setInstitutionType(PSP);
        institutionPspRequest.setTaxCode("taxCode");
        withGeographicData(institutionPspRequest);
        onboardingRequest.setInstitution(institutionPspRequest);
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboardingRequest.getProductId(), true, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);

        Onboarding onboarding1 = new Onboarding();
        Onboarding onboarding2 = new Onboarding();
        onboarding2.setInstitution(institutionPspRequest);

        Mockito.doAnswer(invocation -> Multi.createFrom().items(onboarding1))
                .doAnswer(invocation -> Multi.createFrom().empty())
                .doAnswer(invocation -> Multi.createFrom().items(onboarding2))
                .when(query)
                .stream();

        when(Onboarding.find(any())).thenReturn(query);
        when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertThat(
                () -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto),
                Assertions::assertNotNull);

        asserter.execute(
                () -> {
                    PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
                    PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
                    PanacheMock.verify(Onboarding.class, times(2)).find(any(Document.class));
                    PanacheMock.verify(Onboarding.class, times(1)).find(any(Document.class), any(Document.class));
                    PanacheMock.verifyNoMoreInteractions(Onboarding.class);
                    verify(productService, times(1)).getValidProduct("productParentId");
                });
    }

    @Test
    @RunOnVertxContext
    void onboardingPsp_ProductHasParentNotOnboarded(UniAsserter asserter) {
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId("prod-pagopa");
        Institution institutionPspRequest = new Institution();
        institutionPspRequest.setOrigin(Origin.SELC);
        institutionPspRequest.setInstitutionType(PSP);
        institutionPspRequest.setTaxCode("taxCode");
        onboardingRequest.setInstitution(institutionPspRequest);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboardingRequest.getProductId(), true, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);

        Mockito.doAnswer(invocation -> Multi.createFrom().empty())
                .doAnswer(invocation -> Multi.createFrom().empty())
                .when(query).stream();

        when(Onboarding.find(any())).thenReturn(query);

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), InvalidRequestException.class);

    }

    @Test
    @RunOnVertxContext
    void onboarding_whenUserFoundedAndWillNotUpdate(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingDefaultRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingDefaultRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setInstitutionType(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboardingDefaultRequest.setInstitution(institution);
        onboardingDefaultRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboardingDefaultRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(any(), any())).thenReturn(Uni.createFrom().item(managerResourceWk)));

        asserter.assertThat(() -> onboardingService.onboarding(onboardingDefaultRequest, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenUserFoundedAndWillUpdate(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionPspRequest = new Institution();
        institutionPspRequest.setDescription(DESCRIPTION_FIELD);
        institutionPspRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionPspRequest.setOrigin(Origin.IPA);
        institutionPspRequest.setInstitutionType(InstitutionType.GSP);
        request.setInstitution(institutionPspRequest);
        AdditionalInformations adds = new AdditionalInformations();
        adds.setIpa(false);
        adds.setOtherNote("other");
        request.setAdditionalInformations(adds);
        request.setUserRequester(userRequester);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockPersistOnboarding(asserter);

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        uoResource.setMail1(DIGITAL_ADDRESS_FIELD);
        uoResource.setDescrizioneUo(DESCRIPTION_FIELD);
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));

        asserter.execute(() -> when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse())));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), response -> {
            Assertions.assertEquals(request.getProductId(), response.getProductId());
            Assertions.assertNotNull(response.getUsers().get(0).getUserMailUuid());
        });

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenUserFoundAndWillNotUpdate(UniAsserter asserter) {
        UserRequest wrongManager = UserRequest.builder()
                .name("wrong_name")
                .taxCode("managerTaxCode")
                .role(PartyRole.MANAGER)
                .build();

        Onboarding request = createDummyOnboarding();
        List<UserRequest> users = List.of(wrongManager);
        request.setProductId(PROD_PAGOPA.getValue());
        request.getInstitution().setInstitutionType(InstitutionType.GSP);
        request.getInstitution().setOrigin(Origin.SELC);
        withGeographicData(request.getInstitution());

        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        request.setAdditionalInformations(generateAdditionalInformations());


        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWkSpid));
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockPersistOnboarding(asserter);

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, users, null, userRequesterDto), InvalidRequestException.class);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class, never()).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }


    @Test
    @RunOnVertxContext
    void onboarding_whenUserFoundedAndWillUpdateMailUuid(UniAsserter asserter) {
        // given
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        UserRequest newManager = UserRequest.builder()
                .name("name")
                .taxCode("taxCode")
                .role(PartyRole.MANAGER)
                .email("example@live.it")
                .build();

        Onboarding request = createDummyOnboarding();
        List<UserRequest> users = List.of(newManager);
        request.setProductId(PROD_IO.getValue());
        request.getInstitution().setInstitutionType(InstitutionType.GSP);
        request.setUserRequester(userRequester);


        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockPersistOnboarding(asserter);

        asserter.execute(() -> when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse())));

        // when
        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), response -> {
            // then
            Assertions.assertEquals(request.getProductId(), response.getProductId());
            Assertions.assertNotNull(response.getUsers().get(0).getUserMailUuid());
        });

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenUserNotFoundedAndWillSave(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_IO.getValue());
        request.setInstitution(dummyInstitution());
        request.getInstitution().setOrigin(Origin.SELC);
        withGeographicData(request.getInstitution());
        request.setUserRequester(userRequester);
        final UUID createUserId = UUID.randomUUID();

        mockPersistOnboarding(asserter);

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(any(), any()))
                    .thenReturn(Uni.createFrom().failure(new WebApplicationException(404)));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
            when(userRegistryApi.saveUsingPATCH(any()))
                    .thenReturn(Uni.createFrom().item(UserId.builder().id(createUserId).build()));
        });

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(any(), isNull())).thenReturn(Uni.createFrom().item(institutionResource));


        asserter.execute(() -> when(Onboarding.persistOrUpdate(any(List.class)))
                .thenAnswer(arg -> {
                    List<Onboarding> onboardings = (List<Onboarding>) arg.getArguments()[0];
                    onboardings.get(0).setId(UUID.randomUUID().toString());
                    return Uni.createFrom().nullItem();
                }));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }


    @Test
    @RunOnVertxContext
    void onboarding_shouldThrowExceptionIfUserRegistryFails(UniAsserter asserter) {
        Onboarding onboardingDefaultRequest = createDummyOnboarding();
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.GSP);
        institution.setOrigin(Origin.SELC);
        withGeographicData(institution);
        onboardingDefaultRequest.setInstitution(institution);
        onboardingDefaultRequest.setProductId(PROD_PAGOPA.getValue());
        List<UserRequest> users = List.of(manager);
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        onboardingDefaultRequest.setAdditionalInformations(generateAdditionalInformations());

        mockPersistOnboarding(asserter);

        mockSimpleProductValidAssert(onboardingDefaultRequest.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(any(), any()))
                    .thenReturn(Uni.createFrom().failure(new WebApplicationException()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingDefaultRequest, users, null, userRequesterDto), WebApplicationException.class);
    }

    private AdditionalInformations generateAdditionalInformations() {
        AdditionalInformations additionalInformations = new AdditionalInformations();
        additionalInformations.setBelongRegulatedMarket(true);
        additionalInformations.setRegulatedMarketNote("Note sul mercato regolamentato");
        additionalInformations.setIpa(false);
        additionalInformations.setIpaCode("IPA12345");
        additionalInformations.setEstablishedByRegulatoryProvision(true);
        additionalInformations.setEstablishedByRegulatoryProvisionNote("Nota sulla disposizione normativa");
        additionalInformations.setAgentOfPublicService(false);
        additionalInformations.setAgentOfPublicServiceNote("Nota sull'agente di servizio pubblico");
        additionalInformations.setOtherNote("Altre note");
        return additionalInformations;
    }

    void mockVerifyOnboardingNotFound() {
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().empty());
        when(Onboarding.find(any())).thenReturn(query);
    }

    void mockVerifyOnboardingNotEmpty(UniAsserter asserter) {

        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(createDummyOnboarding()));
            when(Onboarding.find(any())).thenReturn(query);
        });

    }

    private List<Document> queryConditions(Document query) {
        List<Document> conditions = new ArrayList<>();
        collectQueryConditions(query, conditions);
        return conditions;
    }

    private void collectQueryConditions(Document query, List<Document> conditions) {
        conditions.add(query);
        for (Object value : query.values()) {
            if (value instanceof Document nested) {
                collectQueryConditions(nested, conditions);
            } else if (value instanceof List<?> nestedList) {
                nestedList.stream()
                        .filter(Document.class::isInstance)
                        .map(Document.class::cast)
                        .forEach(nested -> collectQueryConditions(nested, conditions));
            }
        }
    }

    private Document queryCondition(Document query, String field) {
        return queryConditions(query).stream()
                .filter(condition -> condition.containsKey(field))
                .findFirst()
                .orElseThrow();
    }

    @Test
    @RunOnVertxContext
    void completeWithoutSignatureVerification_shouldThrowExceptionWhenExpired(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setExpiringDate(LocalDateTime.now().minusDays(1));
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), null),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void completeWithoutSignatureVerification_shouldNotThrowExceptionWhenExpiredAndStatusIsToBeValidated(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setExpiringDate(LocalDateTime.now().minusDays(1));
        onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertThat(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldNotThrowExceptionWhenExpiredAndStatusIsToBeValidated(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setExpiringDate(LocalDateTime.now().minusDays(1));
        onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        //Mock find managerUserfiscal code
        String actualUseUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.assertThat(() -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldThrowExceptionWhenExpiredAndStatusIsNotToBeValidated(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setExpiringDate(LocalDateTime.now().minusDays(1));
        onboarding.setStatus(OnboardingStatus.PENDING);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(() -> onboardingService.complete(onboarding.getId(), null),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldThrowExceptionWhenStatusIsFailed(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.FAILED);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(() -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void completeContractUpdate_shouldRejectWhenStatusIsNotPending(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setWorkflowType(CONTRACT_UPDATE);
        onboarding.setStatus(OnboardingStatus.OVERRIDDEN);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(
                () -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
        asserter.execute(() -> verifyNoInteractions(documentContentControllerApi));
    }

    @Test
    @RunOnVertxContext
    void completeContractUpdate_shouldContinueWhenReferenceOnboardingIsCompleted(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setWorkflowType(CONTRACT_UPDATE);
        onboarding.setStatus(OnboardingStatus.PENDING);
        String referenceOnboardingId = UUID.randomUUID().toString();
        onboarding.setReferenceOnboardingId(referenceOnboardingId);
        Onboarding referenceOnboarding = createDummyOnboarding();
        referenceOnboarding.setId(referenceOnboardingId);
        referenceOnboarding.setStatus(OnboardingStatus.COMPLETED);

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(Onboarding.findByIdOptional(referenceOnboardingId))
                .thenReturn(Uni.createFrom().item(Optional.of(referenceOnboarding))));

        ProductResponse product = mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        asserter.execute(() -> when(productService.getValidProduct(onboarding.getProductId(), onboarding.getTenantId()))
                .thenReturn(Uni.createFrom().item(product)));
        UserResource managerResource = new UserResource();
        managerResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(
                USERS_FIELD_TAXCODE, onboarding.getUsers().get(0).getId()))
                .thenReturn(Uni.createFrom().item(managerResource)));
        IllegalStateException downstreamFailure = new IllegalStateException("Contract update validation passed");
        asserter.execute(() -> when(onboardingUtils.buildUploadSignedContractRequest(
                any(Onboarding.class),
                anyBoolean(),
                any(FormItem.class),
                any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                any(DocumentType.class),
                anyList(),
                anyInt()))
                .thenReturn(Uni.createFrom().failure(downstreamFailure)));

        asserter.assertFailedWith(
                () -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                IllegalStateException.class);
        asserter.execute(() -> {
            verify(onboardingUtils).buildUploadSignedContractRequest(
                    any(Onboarding.class),
                    anyBoolean(),
                    any(FormItem.class),
                    any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                    eq(DocumentType.INSTITUTION),
                    anyList(),
                    anyInt());
        });
    }

    @Test
    @RunOnVertxContext
    void completeContractUpdate_shouldRejectWhenReferenceOnboardingIsNotCompleted(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setWorkflowType(CONTRACT_UPDATE);
        onboarding.setStatus(OnboardingStatus.PENDING);
        String referenceOnboardingId = UUID.randomUUID().toString();
        onboarding.setReferenceOnboardingId(referenceOnboardingId);
        Onboarding referenceOnboarding = createDummyOnboarding();
        referenceOnboarding.setId(referenceOnboardingId);
        referenceOnboarding.setStatus(OnboardingStatus.PENDING);

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(Onboarding.findByIdOptional(referenceOnboardingId))
                .thenReturn(Uni.createFrom().item(Optional.of(referenceOnboarding))));
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        asserter.assertFailedWith(
                () -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
        asserter.execute(() -> verifyNoInteractions(documentContentControllerApi));
    }

    @Test
    @RunOnVertxContext
    void consumeContractUpdate_shouldRejectWhenStatusIsNotPending(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setWorkflowType(CONTRACT_UPDATE);
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(
                () -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
        asserter.execute(() -> verifyNoInteractions(documentContentControllerApi));
    }

    @Test
    @RunOnVertxContext
    void completeWithoutSignatureVerification(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        when(onboardingUtils.buildUploadSignedContractRequest(
                any(Onboarding.class),
                anyBoolean(),
                any(FormItem.class),
                any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                any(DocumentType.class),
                anyList(),
                anyInt()))
                .thenReturn(Uni.createFrom().item(new DocumentContentControllerApi.UploadSignedContractMultipartForm()));

        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));

        asserter.assertThat(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);

    }

    @Test
    @RunOnVertxContext
    void completeWithoutSignatureValidation(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));


        //Mock find managerUserfiscal code
        String actualUseUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));


        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));

        asserter.assertThat(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void completeOnboardingUsersWithoutSignatureValidation(UniAsserter asserter) {
        Onboarding onboarding = createDummyUsersOnboarding();
        onboarding.setProductId("productParentId");
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        //Mock find managerUserfiscal code
        String actualUseUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));

        mockSimpleProductValidAssert(onboarding.getProductId(), true, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));

        asserter.assertThat(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldFailWhenNextStepExceedsRequiredSignatures(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        // Product with SigningConfiguration requiring 2 signatures
        ProductResponse product = createDummyProduct(onboarding.getProductId(), false, false, true);
        SigningConfiguration signingConfig = new SigningConfiguration().skipSignerIdentityCheck(false);
        signingConfig.setRequiredSignatures(2);
        product.setSigningConfiguration(signingConfig);
        asserter.execute(() -> stubProduct(product));

        mockVerifyOnboardingNotFound();

        // Mock find manager user fiscal code
        String actualUserUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUserUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));

        // Document already at signingStep=2, so nextStep=3 > requiredSignatures=2
        org.openapi.quarkus.document_json.model.DocumentResponse docResponse =
                org.openapi.quarkus.document_json.model.DocumentResponse.builder()
                        .signingStep(2)
                        .build();
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().item(docResponse)));

        asserter.assertFailedWith(
                () -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldSucceedWithSigningConfigurationAndValidStep(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        // Product with SigningConfiguration requiring 2 signatures
        ProductResponse product = createDummyProduct(onboarding.getProductId(), false, false, true);
        SigningConfiguration signingConfig = new SigningConfiguration().skipSignerIdentityCheck(false);
        signingConfig.setRequiredSignatures(2);
        product.setSigningConfiguration(signingConfig);
        asserter.execute(() -> stubProduct(product));

        mockVerifyOnboardingNotFound();

        when(onboardingUtils.buildUploadSignedContractRequest(
                any(Onboarding.class),
                anyBoolean(),
                any(FormItem.class),
                any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                any(DocumentType.class),
                anyList(),
                anyInt()))
                .thenReturn(Uni.createFrom().item(new DocumentContentControllerApi.UploadSignedContractMultipartForm()));

        // Document at signingStep=1, so nextStep=2 <= requiredSignatures=2: valid
        org.openapi.quarkus.document_json.model.DocumentResponse docResponse =
                org.openapi.quarkus.document_json.model.DocumentResponse.builder()
                        .signingStep(1)
                        .build();
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().item(docResponse)));

        asserter.assertThat(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldSucceedWhenDocumentNotFound(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        String actualUserUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUserUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        when(onboardingUtils.buildUploadSignedContractRequest(
                any(Onboarding.class),
                anyBoolean(),
                any(FormItem.class),
                any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                any(DocumentType.class),
                anyList(),
                anyInt()))
                .thenReturn(Uni.createFrom().item(new DocumentContentControllerApi.UploadSignedContractMultipartForm()));

        // Simulate document-ms returning 404 (no document exists yet)
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(Response.status(404).build()))));

        asserter.assertThat(() -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void complete_shouldFailWhenDocumentServiceReturnsNon404Error(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        String actualUserUid = onboarding.getUsers().get(0).getId();
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUserUid))
                .thenReturn(Uni.createFrom().item(actualUserResource)));

        // Simulate document-ms returning 500 (should NOT be recovered)
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(Response.status(500).build()))));

        asserter.assertFailedWith(
                () -> onboardingService.completeWithoutSignatureVerification(onboarding.getId(), TEST_FORM_ITEM),
                WebApplicationException.class);
    }

    @Test
    @RunOnVertxContext
    void completeOnboardingUsers_throwProductNotOnboardedInReferenceOnboarding(UniAsserter asserter) {
        Onboarding onboarding = createDummyUsersOnboarding();
        onboarding.setStatus(OnboardingStatus.PENDING);
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        asserter.assertFailedWith(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void completeOnboardingUsers_throwOnboardingNotAllowedException(UniAsserter asserter) {
        Onboarding onboarding = createDummyUsersOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        asserter.execute(() -> when(productService.getValidProduct(eq(onboarding.getProductId()), any()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(Response.status(404).build()))));

        asserter.assertFailedWith(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                OnboardingNotAllowedException.class);
    }

    @Test
    @RunOnVertxContext
    void completeOnboardingUsers_throwInvalidRequestException(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        asserter.assertFailedWith(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    void testOnboardingGet() {
        int page = 0, size = 3;
        Onboarding onboarding = createDummyOnboarding();
        mockFindOnboarding(onboarding);
        OnboardingGetResponse getResponse = getOnboardingGetResponse(onboarding);
        OnboardingGetFilters filters = OnboardingGetFilters.builder()
                .productId("prod-io")
                .taxCode("taxCode")
                .from("2023-12-01")
                .to("2023-12-31")
                .status(OnboardingStatus.COMPLETED)
                .page(page)
                .size(size)
                .build();
        UniAssertSubscriber<OnboardingGetResponse> subscriber = onboardingService
                .onboardingGet(filters)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(getResponse);
    }

    @Test
    void testOnboardingGet2() {
        int page = 0, size = 3;
        Onboarding onboarding = createDummyOnboarding();
        mockFindOnboarding(onboarding);
        OnboardingGetResponse getResponse = getOnboardingGetResponse(onboarding);
        OnboardingGetFilters filters = OnboardingGetFilters.builder()
                .productId("prod-io")
                .taxCode("taxCode")
                .subunitCode("subunitCode")
                .from("2023-12-01")
                .to("2023-12-31")
                .status(OnboardingStatus.COMPLETED)
                .page(page)
                .size(size)
                .build();
        UniAssertSubscriber<OnboardingGetResponse> subscriber = onboardingService
                .onboardingGet(filters)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(getResponse);
    }

    @Test
    void testOnboardingGetWithNoPagination() {
        Onboarding onboarding = createDummyOnboarding();
        ReactivePanacheQuery query = mock(ReactivePanacheQuery.class);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);
        when(Onboarding.find(any(Document.class), eq(null))).thenReturn(query);
        when(query.list()).thenReturn(Uni.createFrom().item(List.of(onboarding)));
        when(query.count()).thenReturn(Uni.createFrom().item(1L));

        OnboardingGetResponse getResponse = getOnboardingGetResponse(onboarding);
        OnboardingGetFilters filters = OnboardingGetFilters.builder()
                .taxCode("taxCode")
                .subunitCode("subunitCode")
                .from("2023-12-01")
                .to("2023-12-31")
                .productIds(List.of("prod-io"))
                .status(OnboardingStatus.COMPLETED)
                .skipPagination(true)
                .build();
        UniAssertSubscriber<OnboardingGetResponse> subscriber = onboardingService
                .onboardingGet(filters)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(getResponse);
    }


    private OnboardingGetResponse getOnboardingGetResponse(Onboarding onboarding) {
        OnboardingGet onboardingGet = onboardingMapper.toGetResponse(onboarding);
        OnboardingGetResponse response = new OnboardingGetResponse();
        response.setCount(1L);
        response.setItems(List.of(onboardingGet));
        return response;
    }

    private void mockFindOnboarding(Onboarding onboarding) {
        ReactivePanacheQuery query = mock(ReactivePanacheQuery.class);
        ReactivePanacheQuery<Onboarding> queryPage = mock(ReactivePanacheQuery.class);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);
        when(Onboarding.find(any(Document.class), eq(null))).thenReturn(query);
        when(query.page(anyInt(), anyInt())).thenReturn(queryPage);
        when(queryPage.list()).thenReturn(Uni.createFrom().item(List.of(onboarding)));
        when(query.count()).thenReturn(Uni.createFrom().item(1L));
    }

    private Onboarding createDummyOnboarding() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(UUID.randomUUID().toString());
        onboarding.setTenantId("AR");
        onboarding.setProductId("prod-id");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setSubunitCode("subunitCode");
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        onboarding.setInstitution(institution);
        onboarding.setUserRequester(userRequester);

        User user = new User();
        user.setId("actual-user-id");
        user.setRole(PartyRole.MANAGER);
        onboarding.setUsers(List.of(user));
        return onboarding;
    }

    private Onboarding createDummyOnboardingWithDelegate() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(UUID.randomUUID().toString());
        onboarding.setTenantId("AR");
        onboarding.setProductId("prod-id");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setSubunitCode("subunitCode");
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        onboarding.setInstitution(institution);
        onboarding.setUserRequester(userRequester);

        User manager = new User();
        manager.setId("manager-user-id");
        manager.setRole(PartyRole.MANAGER);
        User delegate = new User();
        delegate.setId("delegate-user-id");
        delegate.setRole(PartyRole.DELEGATE);
        onboarding.setUsers(List.of(manager, delegate));
        return onboarding;
    }

    private Onboarding createDummyUsersOnboarding() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(UUID.randomUUID().toString());
        onboarding.setTenantId("AR");
        onboarding.setProductId("prod-id");
        onboarding.setReferenceOnboardingId("referenceOnboardinId");
        onboarding.setStatus(OnboardingStatus.COMPLETED);

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setSubunitCode("subunitCode");
        onboarding.setInstitution(institution);

        User user = new User();
        user.setId("actual-user-id");
        user.setRole(PartyRole.MANAGER);
        onboarding.setUsers(List.of(user));
        return onboarding;
    }

    @Test
    void testOnboardingUpdateStatusOK() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ReasonRequest reasonRequest = new ReasonRequest();
        reasonRequest.setUserUid("uuid");
        reasonRequest.setReasonForReject("reason");
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        mockUpdateOnboarding(onboarding.getId(), 1L);
        UniAssertSubscriber<Long> subscriber = onboardingService
                .rejectOnboarding(onboarding.getId(), reasonRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(1L);
    }

    @Test
    void rejectOnboarding_statusIsCOMPLETED() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        PanacheMock.mock(Onboarding.class);
        ReasonRequest reasonRequest = new ReasonRequest();
        reasonRequest.setUserUid("uuid");
        reasonRequest.setReasonForReject("reason");
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        mockUpdateOnboarding(onboarding.getId(), 1L);
        UniAssertSubscriber<Long> subscriber = onboardingService
                .rejectOnboarding(onboarding.getId(), reasonRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void testOnboardingDeleteOnboardingNotFoundOrAlreadyDeleted() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ReasonRequest reasonRequest = new ReasonRequest();
        reasonRequest.setUserUid("uuid");
        reasonRequest.setReasonForReject("reason");
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));
        mockUpdateOnboarding(onboarding.getId(), 0L);

        UniAssertSubscriber<Long> subscriber = onboardingService
                .rejectOnboarding(onboarding.getId(), reasonRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    private void mockUpdateOnboarding(String onboardingId, Long updatedItemCount) {
        ReactivePanacheUpdate query = mock(ReactivePanacheUpdate.class);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.update(any(Document.class))).thenReturn(query);
        when(query.where("tenantId = ?1 and _id = ?2", "AR", onboardingId))
                .thenReturn(Uni.createFrom().item(updatedItemCount));
    }

    @Test
    void onboardingGet() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        UniAssertSubscriber<OnboardingGet> subscriber = onboardingService
                .onboardingGet(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        OnboardingGet actual = subscriber.assertCompleted().awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(onboarding.getId(), actual.getId());
        Assertions.assertEquals(onboarding.getProductId(), actual.getProductId());
    }

    @Test
    void onboardingGet_shouldResourceNotFound() {
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.empty()));
        onboardingService
                .onboardingGet(UUID.randomUUID().toString())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(ResourceNotFoundException.class);
    }

    @Test
    void onboardingPending() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.PENDING);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        UniAssertSubscriber<OnboardingGet> subscriber = onboardingService
                .onboardingPending(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        OnboardingGet actual = subscriber.assertCompleted().awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(onboarding.getId(), actual.getId());
        Assertions.assertEquals(onboarding.getProductId(), actual.getProductId());
    }

    @Test
    void onboardingPending_shouldResourceNotFound() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        onboardingService
                .onboardingPending(UUID.randomUUID().toString())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(ResourceNotFoundException.class);
    }

    @Test
    void onboardingGetWithUserInfo() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        when(userRegistryApi.findByIdUsingGET(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(managerResource));
        when(documentControllerApi.getAttachments(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(List.of("attachment-1")));

        UniAssertSubscriber<OnboardingGet> subscriber = onboardingService
                .onboardingGetWithUserInfo(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        OnboardingGet actual = subscriber.assertCompleted().awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(onboarding.getId(), actual.getId());
        Assertions.assertEquals(onboarding.getProductId(), actual.getProductId());
        Assertions.assertEquals(onboarding.getUsers().size(), actual.getUsers().size());
        Assertions.assertEquals(List.of("attachment-1"), actual.getAttachments());
        UserResponse actualUser = actual.getUsers().get(0);
        Assertions.assertEquals(actualUser.getName(), managerResource.getName().getValue());
        Assertions.assertEquals(actualUser.getSurname(), managerResource.getFamilyName().getValue());
        verify(documentControllerApi, times(1)).getAttachments(onboarding.getId());
    }

    @Test
    void approve() {
        // given
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
        ApproveRequest approveRequest = new ApproveRequest();
        approveRequest.setUserUid("useruid");
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        mockUpdateOnboarding(onboarding.getId(), 1L);

        stubProduct(createDummyProduct(onboarding.getProductId(), false, false, true));

        mockVerifyOnboardingNotFound();

        when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        // when
        UniAssertSubscriber<OnboardingGet> subscriber = onboardingService
                .approve(onboarding.getId(), approveRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        // then
        OnboardingGet actual = subscriber.awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(onboarding.getId(), actual.getId());
        verify(orchestrationService)
                .triggerOrchestrationIfEnabled(onboarding.getId(), null);
    }

    @Test
    void approve_throwExceptionIfOnboardingIsNotToBeValidated() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ApproveRequest approveRequest = new ApproveRequest();
        approveRequest.setUserUid("useruid");
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        stubProduct(createDummyProduct(onboarding.getProductId(), false, false, true));

        onboardingService
                .approve(onboarding.getId(), approveRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void approveCompletion() {
        // given
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
        PanacheMock.mock(Onboarding.class);
        ApproveRequest approveRequest = new ApproveRequest();
        approveRequest.setUserUid("useruid");
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        mockUpdateOnboarding(onboarding.getId(), 1L);

        stubProduct(createDummyProduct(onboarding.getProductId(), false, false, true));

        mockVerifyOnboardingNotFound();

        when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        // when
        UniAssertSubscriber<OnboardingGet> subscriber = onboardingService
                .approve(onboarding.getId(), approveRequest)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        // then
        OnboardingGet actual = subscriber.awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(onboarding.getId(), actual.getId());

        verify(orchestrationService, times(1))
                .triggerOrchestrationIfEnabled(onboarding.getId(), null);
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_importPA(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        request.setInstitution(institutionBaseRequest);
        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));
        asserter.execute(() -> when(documentControllerApi.persistDocumentForImport(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        asserter.assertThat(() -> onboardingService.onboardingImport(request, users, contractImported, null), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            verify(documentControllerApi, times(1)).persistDocumentForImport(any());
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_Onboarding_importPSP(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        request.setProductId(PROD_PAGOPA.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setInstitutionType(PSP);
        PaymentServiceProvider paymentServiceProvider = new PaymentServiceProvider();
        paymentServiceProvider.setAbiCode("abiCode");
        institutionBaseRequest.setPaymentServiceProvider(paymentServiceProvider);
        institutionBaseRequest.setTaxCode("taxCode");
        withGeographicData(institutionBaseRequest);
        request.setInstitution(institutionBaseRequest);
        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setActivatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();
        asserter.execute(() -> when(documentControllerApi.persistDocumentForImport(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        asserter.assertThat(() -> onboardingService.onboardingImport(request, List.of(), contractImported, null), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            verify(documentControllerApi, times(1)).persistDocumentForImport(any());
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_aggregationCompletion(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setInstitutionType(InstitutionType.GSP);
        institutionBaseRequest.setOrigin(Origin.SELC);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        request.setInstitution(institutionBaseRequest);
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        asserter.assertThat(() -> onboardingService.onboardingAggregationCompletion(request, users, null, null), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingCompletion(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        ProductResponse product = createDummyProduct(PROD_INTEROP.getValue(), false, false, true);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setInstitutionType(InstitutionType.GSP);
        institutionBaseRequest.setOrigin(Origin.SELC);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        request.setInstitution(institutionBaseRequest);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        asserter.assertThat(() -> onboardingService.onboardingCompletion(request, users, null), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingCompletion_shouldFailWhenInstitutionTypeNotAllowedForOrigin(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        ProductResponse product = createDummyProduct(PROD_INTEROP.getValue(), false, false, true);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setInstitutionType(InstitutionType.PG);
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        request.setInstitution(institutionBaseRequest);

        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setDescription(DESCRIPTION_FIELD);
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        stubDeniedDecision(asserter,
                org.openapi.quarkus.product_json.model.OnboardingDecisionReason.ORIGIN_INSTITUTION_TYPE_MISMATCH);

        asserter.assertFailedWith(() -> onboardingService.onboardingCompletion(request, users, null),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingPgCompletion(UniAsserter asserter) {
        Onboarding request = new Onboarding();
        ProductResponse product = createDummyProduct(PROD_PN.getValue(), false, false, true);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_PN.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setInstitutionType(InstitutionType.PG);
        institutionBaseRequest.setOrigin(Origin.INFOCAMERE);
        request.setInstitution(institutionBaseRequest);

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        BusinessResource businessResource = new BusinessResource();
        businessResource.setBusinessTaxId("taxCode");
        BusinessesResource resource = new BusinessesResource();
        resource.setBusinesses(List.of(businessResource));
        when(infocamereApi.institutionsByLegalTaxIdUsingPOST(any())).thenReturn(Uni.createFrom().item(resource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        asserter.assertThat(() -> onboardingService.onboardingPgCompletion(request, users), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsers(UniAsserter asserter) {
        OnboardingUserRequest request = new OnboardingUserRequest();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(users);
        request.setInstitutionType(InstitutionType.PA);
        request.setTaxCode("taxCode");
        request.setSubunitCode("subunitCode");
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
        });
    }

    private OnboardingUserRequest prepareOnboardingUsersWithReferencedInstitution(UniAsserter asserter, String institutionId) {
        OnboardingUserRequest request = new OnboardingUserRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager));
        request.setInstitutionType(InstitutionType.PA);
        request.setTaxCode("taxCode");
        request.setSubunitCode("subunitCode");
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        Onboarding referencedOnboarding = createDummyOnboarding();
        referencedOnboarding.getInstitution().setId(institutionId);
        referencedOnboarding.getInstitution().setDigitalAddress("old@pec.it");
        referencedOnboarding.getInstitution().setAddress("Old address");
        referencedOnboarding.getInstitution().setCity("Old city");
        referencedOnboarding.getInstitution().setZipCode("00100");
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(referencedOnboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        return request;
    }

    private static org.openapi.quarkus.core_json.model.InstitutionResponse institutionResponseWithPec(String digitalAddress) {
        org.openapi.quarkus.core_json.model.InstitutionResponse response = new org.openapi.quarkus.core_json.model.InstitutionResponse();
        response.setDigitalAddress(digitalAddress);
        return response;
    }

    private static String persistedDigitalAddress() {
        return persistedInstitution().getDigitalAddress();
    }

    private static Institution persistedInstitution() {
        ArgumentCaptor<Onboarding> persisted = ArgumentCaptor.forClass(Onboarding.class);
        PanacheMock.verify(Onboarding.class).persist(persisted.capture(), any());
        return persisted.getValue().getInstitution();
    }

    @Test
    @RunOnVertxContext
    void onboardingUsers_refreshesInstitutionData(UniAsserter asserter) {
        OnboardingUserRequest request = prepareOnboardingUsersWithReferencedInstitution(asserter, "institutionId");
        org.openapi.quarkus.core_json.model.InstitutionResponse current = institutionResponseWithPec("new@pec.it");
        current.setAddress("New address");
        current.setCity("New city");
        current.setId("differentId");
        current.setTaxCode("differentTaxCode");
        current.setInstitutionType("PSP");
        current.setSubunitCode("differentSubunit");
        org.openapi.quarkus.core_json.model.GeoTaxonomies taxonomy = new org.openapi.quarkus.core_json.model.GeoTaxonomies();
        taxonomy.setCode("001001");
        taxonomy.setDesc("New territory");
        current.setGeographicTaxonomies(List.of(taxonomy));
        asserter.execute(() -> when(coreInstitutionApi.retrieveInstitutionByIdUsingGET("institutionId", null))
                .thenReturn(Uni.createFrom().item(current)));

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), response -> {
            assertNotNull(response);
            Institution institution = persistedInstitution();
            assertEquals("new@pec.it", institution.getDigitalAddress());
            assertEquals("New address", institution.getAddress());
            assertEquals("New city", institution.getCity());
            assertEquals("00100", institution.getZipCode());
            assertEquals("institutionId", institution.getId());
            assertEquals("taxCode", institution.getTaxCode());
            assertEquals(PA, institution.getInstitutionType());
            assertEquals("subunitCode", institution.getSubunitCode());
            assertEquals(Origin.IPA, institution.getOrigin());
            assertEquals("001001", institution.getGeographicTaxonomies().get(0).getCode());
            assertEquals("New territory", institution.getGeographicTaxonomies().get(0).getDesc());
            verify(coreInstitutionApi).retrieveInstitutionByIdUsingGET("institutionId", null);
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsersEa_refreshesInstitutionData(UniAsserter asserter) {
        OnboardingUserRequest request = prepareOnboardingUsersWithReferencedInstitution(asserter, "institutionId");
        org.openapi.quarkus.core_json.model.InstitutionResponse current = institutionResponseWithPec("new@pec.it");
        current.setAddress("New address");
        asserter.execute(() -> when(coreInstitutionApi.retrieveInstitutionByIdUsingGET("institutionId", null))
                .thenReturn(Uni.createFrom().item(current)));

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS_EA), response -> {
            assertNotNull(response);
            assertEquals("New address", persistedInstitution().getAddress());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsers_keepsDigitalAddressWhenInstitutionApiFails(UniAsserter asserter) {
        OnboardingUserRequest request = prepareOnboardingUsersWithReferencedInstitution(asserter, "institutionId");
        asserter.execute(() -> when(coreInstitutionApi.retrieveInstitutionByIdUsingGET("institutionId", null))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("institution-ms unavailable"))));

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), response -> {
            assertNotNull(response);
            Institution institution = persistedInstitution();
            assertEquals("old@pec.it", institution.getDigitalAddress());
            assertEquals("Old address", institution.getAddress());
            assertEquals("Old city", institution.getCity());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsers_keepsInheritedDataWhenCurrentValuesAreBlankOrNull(UniAsserter asserter) {
        OnboardingUserRequest request = prepareOnboardingUsersWithReferencedInstitution(asserter, "institutionId");
        org.openapi.quarkus.core_json.model.InstitutionResponse current = institutionResponseWithPec(" ");
        current.setAddress(" ");
        current.setGeographicTaxonomies(List.of());
        asserter.execute(() -> when(coreInstitutionApi.retrieveInstitutionByIdUsingGET("institutionId", null))
                .thenReturn(Uni.createFrom().item(current)));

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), response -> {
            assertNotNull(response);
            Institution institution = persistedInstitution();
            assertEquals("old@pec.it", institution.getDigitalAddress());
            assertEquals("Old address", institution.getAddress());
            assertEquals("Old city", institution.getCity());
            assertEquals("00100", institution.getZipCode());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsers_skipsDigitalAddressRefreshWithoutInstitutionId(UniAsserter asserter) {
        OnboardingUserRequest request = prepareOnboardingUsersWithReferencedInstitution(asserter, null);

        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), response -> {
            assertNotNull(response);
            assertEquals("old@pec.it", persistedDigitalAddress());
            verify(coreInstitutionApi, never()).retrieveInstitutionByIdUsingGET(any(), any());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdate_refreshesInstitutionData(UniAsserter asserter) {
        OnboardingContractUpdateRequest request = new OnboardingContractUpdateRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager));
        request.setInstitutionType(InstitutionType.PA);
        request.setTaxCode("taxCode");
        request.setSubunitCode("subunitCode");
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        Onboarding referencedOnboarding = createDummyOnboarding();
        referencedOnboarding.setContractUpdateRequired(true);
        referencedOnboarding.getInstitution().setId("institutionId");
        referencedOnboarding.getInstitution().setDigitalAddress("old@pec.it");
        assertNull(referencedOnboarding.getInstitution().getAddress());
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(referencedOnboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        org.openapi.quarkus.core_json.model.InstitutionResponse current = institutionResponseWithPec("new@pec.it");
        current.setAddress("New address");
        current.setCity("New city");
        current.setZipCode("00100");
        asserter.execute(() -> when(coreInstitutionApi.retrieveInstitutionByIdUsingGET("institutionId", null))
                .thenReturn(Uni.createFrom().item(current)));

        asserter.assertThat(() -> onboardingService.onboardingContractUpdate(request, "userId"), response -> {
            assertNotNull(response);
            Institution institution = persistedInstitution();
            assertEquals("new@pec.it", institution.getDigitalAddress());
            assertEquals("New address", institution.getAddress());
            assertEquals("New city", institution.getCity());
            assertEquals("00100", institution.getZipCode());
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdate(UniAsserter asserter) {
        OnboardingContractUpdateRequest request = new OnboardingContractUpdateRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager, delegate1,
                UserRequest.builder().name("delegate2").surname("surname2").taxCode("taxCode_delegate_2")
                        .role(PartyRole.DELEGATE).build(),
                UserRequest.builder().name("delegate3").surname("surname3").taxCode("taxCode_delegate_4")
                        .role(PartyRole.DELEGATE).build()));
        request.setInstitutionType(InstitutionType.PA);
        request.setTaxCode("taxCode");
        request.setSubunitCode("subunitCode");
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        Onboarding referencedOnboarding = createDummyOnboarding();
        referencedOnboarding.setPricingPlan("BASE");
        referencedOnboarding.setAdditionalInformations(new AdditionalInformations());
        referencedOnboarding.setContractUpdateRequired(true);
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(referencedOnboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        asserter.assertThat(() -> onboardingService.onboardingContractUpdate(request, "userId"), response -> {
            assertNotNull(response);
            ArgumentCaptor<Onboarding> persisted = ArgumentCaptor.forClass(Onboarding.class);
            PanacheMock.verify(Onboarding.class).persist(persisted.capture(), any());
            Onboarding onboarding = persisted.getValue();
            assertEquals(CONTRACT_UPDATE, onboarding.getWorkflowType());
            assertEquals(OnboardingStatus.REQUEST, onboarding.getStatus());
            assertEquals(referencedOnboarding.getId(), onboarding.getReferenceOnboardingId());
            assertEquals("BASE", onboarding.getPricingPlan());
            assertSame(referencedOnboarding.getAdditionalInformations(), onboarding.getAdditionalInformations());
            assertNull(onboarding.getPreviousManagerId());
            assertNull(onboarding.getTestEnvProductIds());
            assertEquals(4, onboarding.getUsers().size());
            assertTrue(onboarding.getExpiringDate().isAfter(LocalDateTime.now().plusDays(89)));
            assertTrue(onboarding.getExpiringDate().isBefore(LocalDateTime.now().plusDays(91)));
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingUsersWithNullOnboardingReeferenceId(UniAsserter asserter) {
        OnboardingUserRequest request = new OnboardingUserRequest();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(users);
        request.setInstitutionType(InstitutionType.PA);
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().empty());
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        asserter.assertFailedWith(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS_EA), ResourceNotFoundException.class);

    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdateWithNullOnboardingReferenceId(UniAsserter asserter) {
        OnboardingContractUpdateRequest request = new OnboardingContractUpdateRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager));
        request.setInstitutionType(InstitutionType.PA);
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().empty());
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.assertFailedWith(() -> onboardingService.onboardingContractUpdate(request, "userId"),
                ResourceNotFoundException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdateWithDuplicateManagerAndDelegate(UniAsserter asserter) {
        OnboardingContractUpdateRequest request = new OnboardingContractUpdateRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager, UserRequest.builder().taxCode(manager.getTaxCode())
                .email("delegate@example.com").role(PartyRole.DELEGATE).build()));
        request.setInstitutionType(InstitutionType.PA);
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        Onboarding referencedOnboarding = createDummyOnboarding();
        referencedOnboarding.setContractUpdateRequired(true);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(referencedOnboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.assertFailedWith(() -> onboardingService.onboardingContractUpdate(request, "userId"),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdateWhenFlagMissing(UniAsserter asserter) {
        assertContractUpdateNotRequired(null, asserter);
    }

    @Test
    @RunOnVertxContext
    void onboardingContractUpdateWhenFlagFalse(UniAsserter asserter) {
        assertContractUpdateNotRequired(false, asserter);
    }

    private void assertContractUpdateNotRequired(Boolean contractUpdateRequired, UniAsserter asserter) {
        OnboardingContractUpdateRequest request = new OnboardingContractUpdateRequest();
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(List.of(manager));
        request.setInstitutionType(InstitutionType.PA);
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        Onboarding referencedOnboarding = createDummyOnboarding();
        referencedOnboarding.setContractUpdateRequired(contractUpdateRequired);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(referencedOnboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.assertFailedWith(() -> onboardingService.onboardingContractUpdate(request, "userId"),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboardingUsersWithInstitutions(UniAsserter asserter) {

        OnboardingUserRequest request = new OnboardingUserRequest();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        request.setUsers(users);
        request.setInstitutionType(InstitutionType.PSP);
        request.setOrigin(Origin.IPA.name());
        request.setOriginId("originId");
        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);

        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));


        asserter.assertThat(() -> onboardingService.onboardingUsers(request, "userId", WorkflowType.USERS), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
        });

    }

    @Test
    void testInstitutionOnboardings() {
        Onboarding onboarding = mock(Onboarding.class);
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find(any())).thenReturn(query);
        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings("taxCode", "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        List<OnboardingResponse> response = subscriber.assertCompleted().awaitItem().getItem();
        assertFalse(response.isEmpty());
        assertEquals(1, response.size());

        ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
        PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
        List<Document> conditions = queryConditions(queryCaptor.getValue());
        assertThat(conditions)
                .anyMatch(condition -> "origin".equals(condition.get("institution.origin")));
        assertThat(conditions)
                .anyMatch(condition -> "originId".equals(condition.get("institution.originId")));
    }

    @Test
    @RunOnVertxContext
    void getOnboardingByFilters_keepsOriginAndOriginId(UniAsserter asserter) {
        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().empty());
            when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(
                () -> persistenceHelper.getOnboardingByFilters(
                        "taxCode", "subunitCode", "IPA", "origin-id", "productId")
                        .collect().asList(),
                result -> assertThat(result).isEmpty());

        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class).find(queryCaptor.capture(), any(Document.class));
            List<Document> conditions = queryConditions(queryCaptor.getValue());
            assertThat(conditions)
                    .anyMatch(condition -> "IPA".equals(condition.get("institution.origin")));
            assertThat(conditions)
                    .anyMatch(condition ->
                            "origin-id".equals(condition.get("institution.originId")));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_matchesTaxCodeAcrossOrigins(UniAsserter asserter) {
        String taxCode = "taxCode";
        String subunitCode = "subunitCode";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";
        Onboarding existingOnboarding = createDummyOnboarding();

        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(existingOnboarding));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        taxCode, subunitCode, "SELC", "different-origin-id",
                        status, productId, null),
                result -> assertThat(result).hasSize(1));

        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
            Document query = queryCaptor.getValue();
            List<Document> conditions = queryConditions(query);
            assertThat(queryCondition(query, "institution.taxCode"))
                    .containsEntry("institution.taxCode", taxCode);
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.origin"));
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.originId"));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_blankSubunitCodeMatchesCentralInstitutionValues(UniAsserter asserter) {
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";

        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(createDummyOnboarding()));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        "taxCode", null, "SELC", "origin-id", status, productId, null),
                result -> assertThat(result).hasSize(1));
        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        "taxCode", "", "SELC", "origin-id", status, productId, null),
                result -> assertThat(result).hasSize(1));

        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class, times(2)).find(queryCaptor.capture());
            for (Document query : queryCaptor.getAllValues()) {
                assertThat(queryCondition(query, "institution.subunitCode"))
                        .containsEntry(
                                "institution.subunitCode",
                                new Document("$in", Arrays.asList(null, "")));
            }
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_nonBlankSubunitCodeMatchesExactly(UniAsserter asserter) {
        String subunitCode = "subunitCode";

        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(createDummyOnboarding()));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        "taxCode", subunitCode, "SELC", "origin-id",
                        OnboardingStatus.COMPLETED, "productId", null),
                result -> assertThat(result).hasSize(1));

        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
            assertThat(queryCondition(queryCaptor.getValue(), "institution.subunitCode"))
                    .containsEntry("institution.subunitCode", subunitCode);
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_withoutTaxCodeKeepsOriginFallbackAndGuard(UniAsserter asserter) {
        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(createDummyOnboarding()));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        null, null, "IPA", "foreign-origin-id",
                        OnboardingStatus.COMPLETED, "productId", null),
                result -> assertThat(result).hasSize(1));
        asserter.assertThat(
                () -> onboardingService.verifyOnboarding(
                        null, null, null, null,
                        OnboardingStatus.COMPLETED, "productId", null),
                result -> assertThat(result).hasSize(1));

        asserter.execute(() -> {
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class, times(2)).find(queryCaptor.capture());
            Document foreignQuery = queryCaptor.getAllValues().get(0);
            List<Document> foreignConditions = queryConditions(foreignQuery);
            assertThat(queryCondition(foreignQuery, "institution.origin"))
                    .containsEntry("institution.origin", "IPA");
            assertThat(queryCondition(foreignQuery, "institution.originId"))
                    .containsEntry("institution.originId", "foreign-origin-id");
            assertThat(foreignConditions)
                    .noneMatch(condition -> condition.containsKey("institution.subunitCode"));

            Document guardQuery = queryCaptor.getAllValues().get(1);
            List<Document> guardConditions = queryConditions(guardQuery);
            assertThat(guardConditions)
                    .noneMatch(condition -> condition.containsKey("institution.taxCode"));
            assertThat(guardConditions)
                    .noneMatch(condition -> condition.containsKey("institution.origin"));
            assertThat(guardConditions)
                    .noneMatch(condition -> condition.containsKey("institution.originId"));
            assertThat(guardConditions)
                    .noneMatch(condition -> condition.containsKey("institution.subunitCode"));
        });
    }

    @Test
    void testInstitutionOnboardings_withoutTaxCode_doesNotCallPdv() {
        Onboarding onboarding = mock(Onboarding.class);
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find(any())).thenReturn(query);

        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings(null, "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        List<OnboardingResponse> response = subscriber.assertCompleted().awaitItem().getItem();
        assertFalse(response.isEmpty());
        assertEquals(1, response.size());
        verify(userRegistryApi, never()).searchUsingPOST(any(), any());
    }

    @Test
    void testInstitutionOnboardings_withPersonalFiscalCode_userFoundOnPdv() {
        String personalFiscalCode = "PLTGMR96D20H224Z";
        UUID userId = UUID.randomUUID();

        UserResource userResource = new UserResource();
        userResource.setId(userId);
        when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any()))
                .thenReturn(Uni.createFrom().item(userResource));

        Onboarding onboarding = createDummyOnboarding();
        onboarding.getInstitution().setTaxCode(userId.toString());
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find(any())).thenReturn(query);

        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings(personalFiscalCode, "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        List<OnboardingResponse> response = subscriber.assertCompleted().awaitItem().getItem();
        assertFalse(response.isEmpty());
        assertEquals(1, response.size());
        assertEquals(userId.toString(), response.get(0).getInstitution().getTaxCode());
        verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), any());
    }

    @Test
    void testInstitutionOnboardings_withPersonalFiscalCode_userNotFoundOnPdv() {
        String personalFiscalCode = "RSSMRA85M01H501Z";

        WebApplicationException notFound = mock(WebApplicationException.class);
        Response mockResponse = mock(Response.class);
        when(mockResponse.getStatus()).thenReturn(404);
        when(notFound.getResponse()).thenReturn(mockResponse);
        when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any()))
                .thenReturn(Uni.createFrom().failure(notFound));

        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings(personalFiscalCode, "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        List<OnboardingResponse> response = subscriber.assertCompleted().awaitItem().getItem();
        assertTrue(response.isEmpty());
        verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), any());
    }

    @Test
    void testInstitutionOnboardings_withNumericTaxCode_doesNotCallPdv() {
        String institutionTaxCode = "00000000001";

        Onboarding onboarding = createDummyOnboarding();
        onboarding.getInstitution().setTaxCode(institutionTaxCode);
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
        when(Onboarding.find(any())).thenReturn(query);

        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings(institutionTaxCode, "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        List<OnboardingResponse> response = subscriber.assertCompleted().awaitItem().getItem();
        assertFalse(response.isEmpty());
        assertEquals(1, response.size());
        assertEquals(institutionTaxCode, response.get(0).getInstitution().getTaxCode());
        verify(userRegistryApi, never()).searchUsingPOST(any(), any());
    }

    @Test
    void testInstitutionOnboardings_withPersonalFiscalCode_pdvReturnsError() {
        String personalFiscalCode = "VRDLGI80A01F205X";

        WebApplicationException serverError = mock(WebApplicationException.class);
        Response mockResponse = mock(Response.class);
        when(mockResponse.getStatus()).thenReturn(500);
        when(serverError.getResponse()).thenReturn(mockResponse);
        when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any()))
                .thenReturn(Uni.createFrom().failure(serverError));

        UniAssertSubscriber<List<OnboardingResponse>> subscriber = onboardingService
                .institutionOnboardings(personalFiscalCode, "subunitCode", "origin", "originId", OnboardingStatus.PENDING)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailed();
        verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), any());
    }

    @Test
    void checkRecipientCodeWithValidResponse() {
        String recipientCode = "recipientCode";
        String originId = "originId";
        CustomError customError = CustomError.DENIED_NO_ASSOCIATION;
        UOResource uoResource = Mockito.mock(UOResource.class);

        when(onboardingUtils.getUoFromRecipientCode(recipientCode))
                .thenReturn(Uni.createFrom().item(uoResource));

        when(onboardingUtils.getValidationRecipientCodeError(originId, uoResource))
                .thenReturn(Uni.createFrom().item(customError));

        // Call the method under test
        onboardingService
                .checkRecipientCode(recipientCode, originId)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(customError);
    }

    @Test
    void checkRecipientCodeWithGenericError() {
        final String recipientCode = "recipientCode";
        final String originId = "originId";
        RuntimeException exception = new RuntimeException("Generic error");
        when(onboardingUtils.getUoFromRecipientCode(recipientCode))
                .thenReturn(Uni.createFrom().failure(exception));
        UniAssertSubscriber<CustomError> subscriber = onboardingService
                .checkRecipientCode(recipientCode, originId)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(RuntimeException.class);
    }

    @Test
    void checkRecipientCodeWithResourceNotFound() {
        final String recipientCode = "recipientCode";
        final String originId = "originId";
        ResourceNotFoundException exception = new ResourceNotFoundException("");
        when(onboardingUtils.getUoFromRecipientCode(recipientCode))
                .thenReturn(Uni.createFrom().failure(exception));
        UniAssertSubscriber<CustomError> subscriber = onboardingService
                .checkRecipientCode(recipientCode, originId)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(ResourceNotFoundException.class);
    }

    @Nested
    @TestProfile(OnboardingTestProfile.class)
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class OnboardingServiceDefaultWithSignatureValidationTest {
        // can't be tested
        //@Test
        @RunOnVertxContext
        void complete_shouldThrowExceptionWhenSignatureFail(UniAsserter asserter) {
            Onboarding onboarding = createDummyOnboarding();
            asserter.execute(() -> PanacheMock.mock(Onboarding.class));
            asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                    .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

            //Mock find managerUserfiscal code
            String actualUseUid = onboarding.getUsers().get(0).getId();
            UserResource actualUserResource = new UserResource();
            actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
            asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                    .thenReturn(Uni.createFrom().item(actualUserResource)));

            asserter.assertFailedWith(() -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                    InvalidRequestException.class);
        }

        // can't be tested
        //@Test
        @RunOnVertxContext
        void completeOnboardingUsers_shouldThrowExceptionWhenSignatureFail(UniAsserter asserter) {
            Onboarding onboarding = createDummyUsersOnboarding();
            asserter.execute(() -> PanacheMock.mock(Onboarding.class));
            asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                    .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

            //Mock find managerUserfiscal code
            String actualUseUid = onboarding.getUsers().get(0).getId();
            UserResource actualUserResource = new UserResource();
            actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
            asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                    .thenReturn(Uni.createFrom().item(actualUserResource)));

            asserter.assertFailedWith(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                    InvalidRequestException.class);
        }

        @Test
        @RunOnVertxContext
        void completeOnboardingUsers(UniAsserter asserter) {
            Onboarding onboarding = createDummyUsersOnboarding();
            onboarding.setProductId("productParentId");
            asserter.execute(() -> PanacheMock.mock(Onboarding.class));
            asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                    .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
            asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build())));

            //Mock find managerUserfiscal code
            String actualUseUid = onboarding.getUsers().get(0).getId();
            UserResource actualUserResource = new UserResource();
            actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
            asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                    .thenReturn(Uni.createFrom().item(actualUserResource)));

            mockSimpleProductValidAssert(onboarding.getProductId(), true, asserter, false, true);
            mockVerifyOnboardingNotFound();

            asserter.assertThat(() -> onboardingService.completeOnboardingUsers(onboarding.getId(), TEST_FORM_ITEM),
                    Assertions::assertNotNull);
        }

        @Test
        @RunOnVertxContext
        void complete(UniAsserter asserter) {
            Onboarding onboarding = createDummyOnboarding();
            asserter.execute(() -> PanacheMock.mock(Onboarding.class));
            asserter.execute(() -> when(Onboarding.findByIdOptional(any()))
                    .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));
            asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build())));

            //Mock find managerUserfiscal code
            String actualUseUid = onboarding.getUsers().get(0).getId();
            UserResource actualUserResource = new UserResource();
            actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
            asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, actualUseUid))
                    .thenReturn(Uni.createFrom().item(actualUserResource)));

            mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
            mockVerifyOnboardingNotFound();

            asserter.assertThat(() -> onboardingService.complete(onboarding.getId(), TEST_FORM_ITEM),
                    Assertions::assertNotNull);
        }
    }

    void mockPersistOnboarding(UniAsserter asserter) {
        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.persist(any(Onboarding.class), any()))
                .thenAnswer(arg -> {
                    Onboarding onboarding = (Onboarding) arg.getArguments()[0];
                    onboarding.setId(UUID.randomUUID().toString());
                    onboarding.setInstitution(((Onboarding) arg.getArguments()[0]).getInstitution());
                    return Uni.createFrom().nullItem();
                }));
    }

    private void mockUpdateOnboardingInfo(String onboardingId, Long updatedItemCount) {
        ReactivePanacheUpdate query = mock(ReactivePanacheUpdate.class);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.update(any(Document.class))).thenReturn(query);
        when(query.where("tenantId = ?1 and _id = ?2", "AR", onboardingId))
                .thenReturn(Uni.createFrom().item(updatedItemCount));
    }

    @Test
    void testUpdateOnboardingStatusOK() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);

        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        mockUpdateOnboardingInfo(onboarding.getId(), 1L);
        UniAssertSubscriber<Long> subscriber = onboardingService
                .updateOnboarding(onboarding.getId(), onboarding)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(1L);
    }

    @Test
    void testOnboardingUpdateOnboardingNotFound() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));
        mockUpdateOnboardingInfo(onboarding.getId(), 0L);

        UniAssertSubscriber<Long> subscriber = onboardingService
                .updateOnboarding(onboarding.getId(), onboarding)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void testCheckManager() {
        CheckManagerRequest request = createDummyCheckManagerRequest();
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().items(onboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);
        UserRequest userRequest = new UserRequest();
        userRequest.setRole(PartyRole.MANAGER);

        UserResource userResource = new UserResource();
        userResource.setId(UUID.randomUUID());

        when(userRegistryApi.searchUsingPOST(any(), any())).thenReturn(Uni.createFrom().item(userResource));

        Uni<CheckManagerResponse> result = onboardingService.checkManager(request);
        CheckManagerResponse checkResponse = result.await().indefinitely();

        assertNotNull(checkResponse);
    }

    @Test
    void testCheckManagerWithTrueCheck() {
        final UUID uuid = UUID.randomUUID();
        CheckManagerRequest request = createDummyCheckManagerRequest();
        Onboarding onboarding = createDummyOnboarding();
        onboarding.getUsers().get(0).setId(uuid.toString());
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().items(onboarding));
        when(Onboarding.find((Document) any(), any())).thenReturn(query);
        UserResource userResource = new UserResource();
        userResource.setId(uuid);
        when(userRegistryApi.searchUsingPOST(any(), any()))
                .thenReturn(Uni.createFrom().item(userResource));

        UniAssertSubscriber<CheckManagerResponse> subscriber = onboardingService
                .checkManager(request)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
        CheckManagerResponse response = subscriber.getItem();
        assertNotNull(response);
    }

    @Test
    void testCheckManagerWithEmptyOnboardings() {
        CheckManagerRequest request = createDummyCheckManagerRequest();
        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(query.stream()).thenReturn(Multi.createFrom().empty());
        when(Onboarding.find((Document) any(), any())).thenReturn(query);
        UserResource userResource = new UserResource();
        userResource.setId(UUID.randomUUID());
        when(userRegistryApi.searchUsingPOST(any(), any()))
                .thenReturn(Uni.createFrom().item(userResource));

        UniAssertSubscriber<CheckManagerResponse> subscriber = onboardingService
                .checkManager(request)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
        CheckManagerResponse checkResponse = subscriber.getItem();
        assertNotNull(checkResponse);
        assertFalse(checkResponse.isResponse());
    }

    private static CheckManagerRequest createDummyCheckManagerRequest() {
        CheckManagerRequest request = new CheckManagerRequest();
        UUID userId = UUID.randomUUID();
        request.setUserId(userId);
        return request;
    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPgFailsWhenUserListIsWrong(UniAsserter asserter) {
        assertThrows(InvalidRequestException.class, () -> onboardingService.onboardingUserPg(new Onboarding(), new ArrayList<>()));
    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPgFailsWhenInstitutionWasNotPreviouslyOnboarded(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        List<UserRequest> userRequests = List.of(manager);

        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().empty());
            when(Onboarding.find((Document) any(), any())).thenReturn(query);
        });

        asserter.assertFailedWith(() -> onboardingService.onboardingUserPg(onboarding, userRequests), ResourceNotFoundException.class);
    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPgFailsWhenUserWasAlreadyManager(UniAsserter asserter) {
        Onboarding previousOnboarding = createDummyOnboarding();
        previousOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);

        Onboarding newOnboarding = createDummyOnboarding();
        newOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);

        List<UserRequest> userRequests = List.of(manager);

        mockFindOnboarding(asserter, previousOnboarding);
        mockSimpleProductValidAssert(newOnboarding.getProductId(), false, asserter, false, true);
        mockSimpleSearchPOSTAndPersist(asserter);

        mockRetrieveUserInstitutions(newOnboarding.getInstitution().getId(), true, asserter);

        asserter.assertFailedWith(() -> onboardingService.onboardingUserPg(newOnboarding, userRequests), InvalidRequestException.class);

    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPgFailsWhenUserIsNotManagerOnInfocamereRegistry(UniAsserter asserter) {
        Onboarding previousOnboarding = createDummyOnboarding();
        previousOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        previousOnboarding.getInstitution().setOrigin(Origin.INFOCAMERE);

        Onboarding newOnboarding = createDummyOnboarding();
        newOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        newOnboarding.getInstitution().setOrigin(Origin.INFOCAMERE);

        List<UserRequest> userRequests = List.of(manager);

        mockFindOnboarding(asserter, previousOnboarding);
        mockSimpleProductValidAssert(newOnboarding.getProductId(), false, asserter, false, true);
        mockSimpleSearchPOSTAndPersist(asserter);

        mockRetrieveUserInstitutions(newOnboarding.getInstitution().getId(), false, asserter);

        asserter.execute(() -> when(infocamereApi.institutionsByLegalTaxIdUsingPOST(any()))
                .thenReturn(Uni.createFrom().item(new BusinessesResource())));

        asserter.assertFailedWith(() -> onboardingService.onboardingUserPg(newOnboarding, userRequests), InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPgFailsWhenUserIsNotManagerOnAdeRegistry(UniAsserter asserter) {
        Onboarding previousOnboarding = createDummyOnboarding();
        previousOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        previousOnboarding.getInstitution().setOrigin(Origin.ADE);

        Onboarding newOnboarding = createDummyOnboarding();
        newOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        newOnboarding.getInstitution().setOrigin(Origin.ADE);

        List<UserRequest> userRequests = List.of(manager);

        mockFindOnboarding(asserter, previousOnboarding);
        mockSimpleProductValidAssert(newOnboarding.getProductId(), false, asserter, false, true);
        mockSimpleSearchPOSTAndPersist(asserter);

        mockRetrieveUserInstitutions(newOnboarding.getInstitution().getId(), false, asserter);

        LegalVerificationResult legalVerificationResult = new LegalVerificationResult();
        legalVerificationResult.setVerificationResult(false);

        asserter.execute(() -> when(nationalRegistriesApi.verifyLegalUsingGET(any(), any()))
                .thenReturn(Uni.createFrom().item(legalVerificationResult)));

        asserter.assertFailedWith(() -> onboardingService.onboardingUserPg(newOnboarding, userRequests), InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void testOnboardingUserPg(UniAsserter asserter) {
        Onboarding previousOnboarding = createDummyOnboarding();
        previousOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        previousOnboarding.getInstitution().setOrigin(Origin.ADE);

        Onboarding newOnboarding = createDummyOnboarding();
        newOnboarding.getInstitution().setInstitutionType(InstitutionType.PG);
        newOnboarding.getInstitution().setOrigin(Origin.ADE);

        List<UserRequest> userRequests = List.of(manager);

        mockFindOnboarding(asserter, previousOnboarding);
        mockSimpleProductValidAssert(newOnboarding.getProductId(), false, asserter, false, true);
        mockSimpleSearchPOSTAndPersist(asserter);

        mockRetrieveUserInstitutions(newOnboarding.getInstitution().getId(), false, asserter);

        LegalVerificationResult legalVerificationResult = new LegalVerificationResult();
        legalVerificationResult.setVerificationResult(true);

        asserter.execute(() -> when(nationalRegistriesApi.verifyLegalUsingGET(any(), any()))
                .thenReturn(Uni.createFrom().item(legalVerificationResult)));

        asserter.execute(() -> when(Onboarding.persistOrUpdate(any(List.class)))
                .thenAnswer(arg -> {
                    List<Onboarding> onboardings = (List<Onboarding>) arg.getArguments()[0];
                    onboardings.get(0).setId(UUID.randomUUID().toString());
                    return Uni.createFrom().nullItem();
                }));

        asserter.execute(() -> when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse())));

        asserter.assertNotNull(() -> onboardingService.onboardingUserPg(newOnboarding, userRequests));
    }

    private void mockRetrieveUserInstitutions(String institutionId, boolean shouldRetrieveUser, UniAsserter asserter) {
        UserInstitutionResponse userInstitutionResponse = new UserInstitutionResponse();
        userInstitutionResponse.setId("test");
        userInstitutionResponse.setInstitutionId(institutionId);

        asserter.execute(() -> when(userInstitutionApi.retrieveUserInstitutions(any(), any(), any(), any(), any(), any()))
                .thenReturn(Uni.createFrom().item(shouldRetrieveUser ? List.of(userInstitutionResponse) : Collections.emptyList())));
    }

    @Test
    @RunOnVertxContext
    void onboardingAggregationImportTest(UniAsserter asserter) {
        // given
        Onboarding request = new Onboarding();
        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        request.setBilling(billing);
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_PN.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        request.setInstitution(institutionBaseRequest);
        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.persistDocumentForImport(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        List<AggregateInstitutionRequest> aggregates = new ArrayList<>();
        AggregateInstitutionRequest aggregateInstitutionRequest = new AggregateInstitutionRequest();
        aggregateInstitutionRequest.setTaxCode("taxCode");
        aggregateInstitutionRequest.setUsers(List.of(delegate1));

        AggregateInstitutionRequest aggregateInstitutionRequest2 = new AggregateInstitutionRequest();
        aggregateInstitutionRequest2.setTaxCode("taxCode");
        aggregateInstitutionRequest2.setSubunitCode("subunitCode");
        aggregateInstitutionRequest2.setUsers(List.of(delegate2));

        AggregateInstitutionRequest aggregateInstitutionRequest3 = new AggregateInstitutionRequest();
        aggregateInstitutionRequest3.setTaxCode("taxCode2");
        aggregateInstitutionRequest3.setUsers(List.of(delegate3));

        aggregates.add(aggregateInstitutionRequest);
        aggregates.add(aggregateInstitutionRequest2);
        aggregates.add(aggregateInstitutionRequest3);

        User user1 = new User("test1", PartyRole.DELEGATE, null, null);
        User user2 = new User("test2", PartyRole.DELEGATE, null, null);
        User user3 = new User("test3", PartyRole.DELEGATE, null, null);


        AggregateInstitution aggregateInstitution1 = new AggregateInstitution();
        aggregateInstitution1.setTaxCode("taxCode");
        aggregateInstitution1.setUsers(List.of(user1));

        AggregateInstitution aggregateInstitution2 = new AggregateInstitution();
        aggregateInstitution2.setTaxCode("taxCode");
        aggregateInstitution2.setSubunitCode("subunitCode");
        aggregateInstitution2.setUsers(List.of(user2));

        AggregateInstitution aggregateInstitution3 = new AggregateInstitution();
        aggregateInstitution3.setTaxCode("taxCode2");
        aggregateInstitution3.setUsers(List.of(user3));

        request.setAggregates(List.of(aggregateInstitution1, aggregateInstitution2, aggregateInstitution3));

        // when
        asserter.assertThat(() -> onboardingService.onboardingAggregationImport(request, contractImported, users, aggregates, null),
                Assertions::assertNotNull);

        // then
        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    void deleteOnboarding_statusIsPENDING() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.PENDING);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboarding(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboarding_workflowTypeUSERS() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboarding(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboarding_workflowTypeCONTRACT_UPDATE() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.CONTRACT_UPDATE);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboarding(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
        verifyNoInteractions(orchestrationService);
    }

    @Test
    void testDeleteOnboardingStatusOK() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        mockUpdateOnboarding(onboarding.getId(), 1L);
        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboarding(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(1L);
    }

    @Test
    void testDeleteOnboardingNotFoundOrAlreadyDeleted() {
        Onboarding onboarding = createDummyOnboarding();
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));
        mockUpdateOnboarding(onboarding.getId(), 0L);

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboarding(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void retrieveOnboardingByInstitutionId_shouldReturnMappedObject_whenOnboardingExists() {
        // Arrange
        String institutionId = "inst-001";
        String productId = "prod-abc";

        Onboarding onboarding = new Onboarding();
        Institution institution = new Institution();
        institution.setId(institutionId);
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setProductId(productId);
        onboarding.setInstitution(institution); // usa un costruttore/dummy appropriato

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any(Document.class))).thenReturn(query);
        when(query.firstResult()).thenReturn(Uni.createFrom().item(onboarding));

        // Act
        OnboardingGet result = onboardingService
                .retrieveOnboardingByInstitutionId(institutionId, productId)
                .await().indefinitely();

        // Assert
        assertNotNull(result);
        assertEquals(productId, result.getProductId()); // verifica sui campi, non equals()
        assertEquals(institutionId, result.getInstitution().getId());

        ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
        PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
        List<Document> conditions = queryCaptor.getValue().getList("$and", Document.class);
        Document onboardingQuery = conditions.get(1);
        assertThat((Document) onboardingQuery.get("workflowType"))
                .containsEntry("$ne", CONTRACT_UPDATE.name());
        assertThat(onboardingQuery).doesNotContainKey("referenceOnboardingId");
    }

    @Test
    void retrieveOnboardingByInstitutionId_shouldThrowNotFound_whenNoResult() {

        String institutionId = "inst-404";
        String productId = "prod-404";

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = mock(ReactivePanacheQuery.class);

        when(Onboarding.find(any(Document.class))).thenReturn(query);
        when(query.firstResult()).thenReturn(Uni.createFrom().nullItem());

        ResourceNotFoundException exception = assertThrows(ResourceNotFoundException.class, () ->
                onboardingService
                        .retrieveOnboardingByInstitutionId(institutionId, productId)
                        .await().indefinitely()
        );

        assertTrue(exception.getMessage().contains("institutionId=" + institutionId));
        assertTrue(exception.getMessage().contains("productId=" + productId));
    }


    private void mockFindOnboarding(UniAsserter asserter, Onboarding onboarding) {
        asserter.execute(() -> {
            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));
            when(Onboarding.find((Document) any(), any())).thenReturn(query);
        });
    }

    Institution dummyInstitution() {
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.GSP);
        return institution;
    }

    private static void withGeographicData(Institution institution) {
        institution.setCity("Roma");
        institution.setCounty("RM");
        institution.setCountry("IT");
        institution.setIstatCode("058091");
    }

    @Test
    @RunOnVertxContext
    void onboarding_prv_whenProductIsNotAllowedAndInstitutionTaxCodeIsAllowed(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode-OK");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);

        ProductResponse product = mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        product.getFeatures().setEnabled(false);
        product.getFeatures().setAllowedInstitutionTaxCode(List.of("taxCode-OK"));

        mockVerifyOnboardingNotFound();

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_verifyExpirationDateWhenIsSet(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.PDND_INFOCAMERE);
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.PRV);
        institutionBaseRequest.setTaxCode("taxCode");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);

        ProductResponse product = mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        product.getFeatures().setExpirationDays(Integer.valueOf("30"));

        asserter.execute(() -> when(productService.getProductExpirationDays(request.getProductId()))
                .thenReturn(Uni.createFrom().item(30)));

        mockVerifyOnboardingNotFound();

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_prvPfSuccessfulUserSearchAndOnboarding(UniAsserter asserter) {
        String taxCode = "RSSMRA80A01H501U";
        String subunitCode = "subunitCode";
        String origin = "origin";
        String originId = "originId";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";
        InstitutionType institutionType = InstitutionType.PRV_PF;

        UserResource userResource = new UserResource();
        userResource.setId(UUID.randomUUID());

        OnboardingResponse onboardingResponse = new OnboardingResponse();
        onboardingResponse.setId("onboardingId");

        asserter.execute(() -> {
            ProductResponse product = new ProductResponse()
                    .productId(productId)
                    .compatibleInstitutionTypes(List.of());
            when(productService.getProduct(productId)).thenReturn(Uni.createFrom().item(product));
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any(UserSearchDto.class)))
                    .thenReturn(Uni.createFrom().item(userResource));

            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(createDummyOnboarding()));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(() ->
                        onboardingService.verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType),
                result -> {
                    assertThat(result).isNotNull();
                    assertThat(result).hasSize(1);
                });

        asserter.execute(() -> {
            verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), argThat(dto ->
                    dto.getFiscalCode().equals(taxCode)));
            ArgumentCaptor<Document> queryCaptor = ArgumentCaptor.forClass(Document.class);
            PanacheMock.verify(Onboarding.class).find(queryCaptor.capture());
            Document query = queryCaptor.getValue();
            assertThat(queryCondition(query, "institution.taxCode"))
                    .containsEntry("institution.taxCode", userResource.getId().toString());
            List<Document> conditions = queryConditions(query);
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.origin"));
            assertThat(conditions)
                    .noneMatch(condition -> condition.containsKey("institution.originId"));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_prvPfUserNotFoundReturnsEmpty(UniAsserter asserter) {
        String taxCode = "RSSMRA80A01H501U";
        String subunitCode = "subunitCode";
        String origin = "origin";
        String originId = "originId";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";
        InstitutionType institutionType = InstitutionType.PRV_PF;

        WebApplicationException notFoundException = new WebApplicationException(Response.status(404).build());

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any(UserSearchDto.class)))
                    .thenReturn(Uni.createFrom().failure(notFoundException));
        });

        asserter.assertThat(() ->
                        onboardingService.verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType),
                result -> {
                    assertThat(result).isNotNull();
                    assertThat(result).isEmpty();
                });

        asserter.execute(() -> {
            verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), argThat(dto ->
                    dto.getFiscalCode().equals(taxCode)));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_prvPfSuccessfulUserSearchAndReferenceOnboardingId(UniAsserter asserter) {
        final String taxCode = "RSSMRA80A01H501U";
        final String subunitCode = "subunitCode";
        final String origin = "origin";
        final String originId = "originId";
        final String productId = "productId";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        InstitutionType institutionType = InstitutionType.PRV_PF;

        UserResource userResource = new UserResource();
        userResource.setId(UUID.randomUUID());

        Onboarding onboarding = createDummyOnboarding();
        onboarding.setReferenceOnboardingId("referenceOnboardingId");

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any(UserSearchDto.class)))
                    .thenReturn(Uni.createFrom().item(userResource));

            PanacheMock.mock(Onboarding.class);
            ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
            when(query.stream()).thenReturn(Multi.createFrom().items(onboarding));
            when(Onboarding.find(any(Document.class))).thenReturn(query);
        });

        asserter.assertThat(() ->
                        onboardingService.verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType),
                result -> {
                    assertThat(result).isNotNull();
                    assertThat(result).hasSize(0);
                });

        asserter.execute(() -> {
            verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), argThat(dto ->
                    dto.getFiscalCode().equals(taxCode)));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_prvPfUserSearchThrowsWebApplicationException(UniAsserter asserter) {
        String taxCode = "RSSMRA80A01H501U";
        String subunitCode = "subunitCode";
        String origin = "origin";
        String originId = "originId";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";
        InstitutionType institutionType = InstitutionType.PRV_PF;

        WebApplicationException serverErrorException = new WebApplicationException(Response.status(500).build());

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any(UserSearchDto.class)))
                    .thenReturn(Uni.createFrom().failure(serverErrorException));
        });

        asserter.assertFailedWith(() ->
                        onboardingService.verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType),
                WebApplicationException.class);

        asserter.execute(() -> {
            verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), argThat(dto ->
                    dto.getFiscalCode().equals(taxCode)));
        });
    }

    @Test
    @RunOnVertxContext
    void verifyOnboarding_prvPfUserSearchThrowsOtherException(UniAsserter asserter) {
        String taxCode = "RSSMRA80A01H501U";
        String subunitCode = "subunitCode";
        String origin = "origin";
        String originId = "originId";
        OnboardingStatus status = OnboardingStatus.COMPLETED;
        String productId = "productId";
        InstitutionType institutionType = InstitutionType.PRV_PF;

        RuntimeException runtimeException = new RuntimeException("Generic error");

        asserter.execute(() -> {
            when(userRegistryApi.searchUsingPOST(eq(USERS_FIELD_LIST), any(UserSearchDto.class)))
                    .thenReturn(Uni.createFrom().failure(runtimeException));
        });

        asserter.assertFailedWith(() ->
                        onboardingService.verifyOnboarding(taxCode, subunitCode, origin, originId, status, productId, institutionType),
                RuntimeException.class);

        asserter.execute(() -> {
            verify(userRegistryApi).searchUsingPOST(eq(USERS_FIELD_LIST), argThat(dto ->
                    dto.getFiscalCode().equals(taxCode)));
        });
    }

    @Test
    @RunOnVertxContext
    void onboardingScecTest(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding request = new Onboarding();
        List<UserRequest> users = List.of(manager);
        request.setProductId(PROD_INTEROP.getValue());
        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setOriginId("taxCode-OK");
        institutionBaseRequest.setDescription("name");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDigitalAddress("pec");
        institutionBaseRequest.setInstitutionType(InstitutionType.SCEC);
        institutionBaseRequest.setTaxCode("taxCode-OK");
        request.setInstitution(institutionBaseRequest);
        request.setUserRequester(userRequester);
        mockPersistOnboarding(asserter);

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(pdndBusinessResource));

        mockSimpleSearchPOSTAndPersist(asserter);

        ProductResponse product = mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        product.getFeatures().setEnabled(false);
        product.getFeatures().setAllowedInstitutionTaxCode(List.of("taxCode-OK"));

        mockVerifyOnboardingNotFound();

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("S01G");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertThat(() -> onboardingService.onboarding(request, users, null, userRequesterDto), onboardingResponse -> {
            assertNotNull(onboardingResponse);
            assertEquals(WorkflowType.CONTRACT_REGISTRATION.name(), onboardingResponse.getWorkflowType());
            assertEquals("REQUEST", onboardingResponse.getStatus());
        });

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });

    }

    @Test
    @RunOnVertxContext
    void onboarding_whenIsNotAggregatorAndNotIo_test(UniAsserter asserter) {
        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_INTEROP.getValue());

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().item(createDummyOnboarding()));


        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertFailedWith(() -> onboardingService.onboardingImport(onboarding, users, contractImported, null), ResourceConflictException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenIsAggregatorAndNotIo_test(UniAsserter asserter) {
        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_INTEROP.getValue());
        onboarding.setIsAggregator(Boolean.TRUE);

        AggregateInstitutionRequest aggregateInstitution = new AggregateInstitutionRequest();
        aggregateInstitution.setDescription("test");
        List<AggregateInstitutionRequest> aggregateInstitutions = List.of(aggregateInstitution);


        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding));


        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertFailedWith(() -> onboardingService.onboardingAggregationImport(onboarding, contractImported, users, aggregateInstitutions, null), ResourceConflictException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenIsAggregatorAndProductIo_test(UniAsserter asserter) {
        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        AggregateInstitutionRequest aggregateInstitution = new AggregateInstitutionRequest();
        aggregateInstitution.setDescription("test");
        List<AggregateInstitutionRequest> aggregateInstitutions = List.of(aggregateInstitution);


        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.setIsAggregator(Boolean.TRUE);
        onboarding.setWorkflowType(CONTRACT_REGISTRATION);

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);

        Onboarding onboarding2 = new Onboarding();
        onboarding2.setWorkflowType(CONFIRMATION_AGGREGATE);

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding2));


        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.persistDocumentForImport(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertThat(() -> onboardingService.onboardingAggregationImport(onboarding, contractImported, users, aggregateInstitutions, null), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class, times(2)).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenIsAggregatorTest_throwsIncrementException(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");
        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        AggregateInstitutionRequest aggregateInstitution = new AggregateInstitutionRequest();
        aggregateInstitution.setDescription("test");
        List<AggregateInstitutionRequest> aggregateInstitutions = List.of(aggregateInstitution);

        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.setIsAggregator(Boolean.TRUE);
        onboarding.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATE);

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);
        onboarding.setUserRequester(userRequester);

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        Onboarding onboarding2 = new Onboarding();
        onboarding2.setWorkflowType(IMPORT_AGGREGATION);

        User manager = new User();
        manager.setId("22323233");
        manager.setRole(PartyRole.MANAGER);
        onboarding.setUsers(List.of(manager));

        List<Onboarding> onboardingList = List.of(onboarding, onboarding2);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(Onboarding.find(any(Document.class), any(Document.class))).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().iterable(onboardingList));


        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertThat(() -> onboardingService.onboardingAggregationImport(
                onboarding, contractImported, users, aggregateInstitutions, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class, times(3)).find(any(Document.class));
            PanacheMock.verify(Onboarding.class, times(1)).find(any(Document.class), any(Document.class));
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });

    }


    @Test
    @RunOnVertxContext
    void onboarding_whenIsAggregatorAndProductIo(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        AggregateInstitutionRequest aggregateInstitution = new AggregateInstitutionRequest();
        aggregateInstitution.setDescription("test");
        List<AggregateInstitutionRequest> aggregateInstitutions = List.of(aggregateInstitution);


        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.setIsAggregator(Boolean.TRUE);
        onboarding.setWorkflowType(CONTRACT_REGISTRATION);

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);
        onboarding.setUserRequester(userRequester);

        Onboarding onboarding2 = new Onboarding();
        onboarding2.setProductId(PROD_IO.name());
        onboarding2.setWorkflowType(CONFIRMATION_AGGREGATE);
        onboarding2.setReferenceOnboardingId("referenceOnboardingId");

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding2));


        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertThat(() -> onboardingService.onboarding(onboarding, users, aggregateInstitutions, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class, times(1)).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenIsAggregatorAndProductPagoPa_test(UniAsserter asserter) {
        Onboarding onboarding = new Onboarding();

        Billing billing = new Billing();
        billing.setRecipientCode("recipientCode");
        onboarding.setBilling(billing);

        AggregateInstitutionRequest aggregateInstitution = new AggregateInstitutionRequest();
        aggregateInstitution.setDescription("test");
        List<AggregateInstitutionRequest> aggregateInstitutions = List.of(aggregateInstitution);


        List<UserRequest> users = List.of(manager);
        onboarding.setProductId(PROD_PAGOPA.getValue());
        onboarding.setIsAggregator(Boolean.TRUE);
        onboarding.setWorkflowType(CONTRACT_REGISTRATION);

        Institution institutionBaseRequest = new Institution();
        institutionBaseRequest.setOrigin(Origin.IPA);
        institutionBaseRequest.setInstitutionType(InstitutionType.PA);
        institutionBaseRequest.setTaxCode("taxCode");
        institutionBaseRequest.setImported(true);
        institutionBaseRequest.setDescription(DESCRIPTION_FIELD);
        institutionBaseRequest.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        onboarding.setInstitution(institutionBaseRequest);

        Onboarding onboarding2 = new Onboarding();
        onboarding2.setWorkflowType(CONFIRMATION_AGGREGATE);

        OnboardingImportContract contractImported = new OnboardingImportContract();
        contractImported.setFileName("filename");
        contractImported.setFilePath("filepath");
        contractImported.setCreatedAt(LocalDateTime.now());
        contractImported.setContractType("type");

        mockPersistOnboarding(asserter);

        mockSimpleSearchPOSTAndPersist(asserter);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);

        PanacheMock.mock(Onboarding.class);
        ReactivePanacheQuery query = Mockito.mock(ReactivePanacheQuery.class);
        when(Onboarding.find(any())).thenReturn(query);
        when(query.stream()).thenReturn(Multi.createFrom().item(onboarding2));


        asserter.execute(() -> when(userRegistryApi.updateUsingPATCH(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));

        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIPA");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");
        when(uoApi.findByUnicodeUsingGET1(any(), any()))
                .thenReturn(Uni.createFrom().item(uoResource));

        InstitutionResource institutionResource = new InstitutionResource();
        institutionResource.setCategory("L37");
        institutionResource.setDescription(DESCRIPTION_FIELD);
        institutionResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institutionResource.setIstatCode("istatCode");
        asserter.execute(() -> when(institutionRegistryProxyApi.findIpaInstitutionByTaxCodeOnSearchEngine(eq(institutionBaseRequest.getTaxCode()), isNull()))
                .thenReturn(Uni.createFrom().item(institutionResource)));

        GeographicTaxonomyResource geographicTaxonomyResource = new GeographicTaxonomyResource();
        geographicTaxonomyResource.setCountryAbbreviation("IT");
        geographicTaxonomyResource.setProvinceAbbreviation("RM");
        geographicTaxonomyResource.setDesc("desc");
        asserter.execute(() -> when(geographicTaxonomiesApi.retrieveGeoTaxonomiesByCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(geographicTaxonomyResource)));

        asserter.assertFailedWith(() -> onboardingService.onboardingAggregationImport(onboarding, contractImported, users, aggregateInstitutions, null), ResourceConflictException.class);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned_shouldSuccessfullyUploadContractAndUpdateOnboarding(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        String onboardingId = onboarding.getId();

        // Mock di Onboarding - DEVE RIMANERE ATTIVO PER TUTTA LA DURATA
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));
        when(Onboarding.findById(any()))
                .thenReturn(Uni.createFrom().item(onboarding));
        mockUpdateOnboarding(onboardingId, 1L);
        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, "actual-user-id"))
                .thenReturn(Uni.createFrom().item(actualUserResource)));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.updateDocumentUpdatedAt(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));

        asserter.assertThat(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                result -> {
                    Assertions.assertNotNull(result);
                    Assertions.assertEquals(onboarding.getId(), result.getId());
                    Assertions.assertNotNull(result.getUpdatedAt());
                });
        asserter.execute(() -> {
            verify(documentContentControllerApi, times(1)).uploadSignedContract(any(), eq(onboardingId));
            verify(documentControllerApi, times(1)).updateDocumentUpdatedAt(onboardingId);
        });
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned(UniAsserter asserter) {

        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.getInstitution().setInstitutionType(PA);
        String onboardingId = onboarding.getId();

        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));
        when(Onboarding.findById(any()))
                .thenReturn(Uni.createFrom().item(onboarding));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, "actual-user-id"))
                .thenReturn(Uni.createFrom().item(actualUserResource)));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.updateDocumentUpdatedAt(any()))
                .thenReturn(Uni.createFrom().item(Response.noContent().build())));
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));

        mockUpdateOnboarding(onboardingId, 1L);

        asserter.assertThat(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                result -> {
                    Assertions.assertNotNull(result);
                    Assertions.assertEquals(onboarding.getId(), result.getId());
                });
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned_whenDocumentServiceReturnsError_shouldFail(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        String onboardingId = onboarding.getId();

        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findByIdOptional(any()))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding)));

        mockSimpleProductValidAssert(onboarding.getProductId(), false, asserter, false, true);
        UserResource actualUserResource = new UserResource();
        actualUserResource.setFiscalCode("ACTUAL-FISCAL-CODE");
        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(USERS_FIELD_TAXCODE, "actual-user-id"))
                .thenReturn(Uni.createFrom().item(actualUserResource)));
        asserter.execute(() -> when(documentContentControllerApi.uploadSignedContract(any(), any()))
                .thenReturn(Uni.createFrom().item(Response.status(500).build())));
        asserter.execute(() -> when(documentControllerApi.getDocumentByOnboardingId(any()))
                .thenReturn(Uni.createFrom().nullItem()));
        asserter.execute(() -> when(onboardingUtils.buildUploadSignedContractRequest(
                any(Onboarding.class),
                anyBoolean(),
                any(FormItem.class),
                any(org.openapi.quarkus.product_json.model.ProductResponse.class),
                any(DocumentType.class),
                anyList(),
                anyInt()))
                .thenReturn(Uni.createFrom().item(new DocumentContentControllerApi.UploadSignedContractMultipartForm())));
        asserter.execute(() -> when(onboardingUtils.ensureSuccessfulDocumentResponse(any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(500))));

        asserter.assertFailedWith(
                () -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                WebApplicationException.class);
        asserter.execute(() -> {
            verify(documentControllerApi, never()).updateDocumentUpdatedAt(any());
        });
    }


    @Test
    @RunOnVertxContext
    void uploadContractSigned_whenOnboardingNotFound_shouldThrowInvalidRequestException(UniAsserter asserter) {
        String onboardingId = "non-existent-id";

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboardingId))
                .thenReturn(Uni.createFrom().item(Optional.empty())));

        asserter.assertFailedWith(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned_whenOnboardingNotCompleted_shouldThrowInvalidRequestException(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.PENDING);
        String onboardingId = onboarding.getId();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboardingId))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned_whenUploadFileToAzureFails_shouldPropagateException(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        String onboardingId = onboarding.getId();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboardingId))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        asserter.assertFailedWith(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                RuntimeException.class);
    }

    @Test
    @RunOnVertxContext
    void uploadContractSigned_whenUpdateOnboardingFails_shouldPropagateException(UniAsserter asserter) {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        String onboardingId = onboarding.getId();

        asserter.execute(() -> PanacheMock.mock(Onboarding.class));
        asserter.execute(() -> when(Onboarding.findByIdOptional(onboardingId))
                .thenReturn(Uni.createFrom().item(Optional.of(onboarding))));

        // Mock update onboarding to fail
        asserter.execute(() -> {
            ReactivePanacheUpdate query = mock(ReactivePanacheUpdate.class);
            when(Onboarding.update(any(Document.class))).thenReturn(query);
            when(query.where("tenantId = ?1 and _id = ?2", "AR", onboardingId))
                    .thenReturn(Uni.createFrom().failure(new RuntimeException("DB update failed")));
        });

        asserter.assertFailedWith(() -> onboardingService.uploadContractSigned(onboardingId, TEST_FORM_ITEM),
                RuntimeException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenValidIndividualCFWithAllowIndividualOnboarding_shouldSucceed(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();
        String individualCF = "RSSMRA80A01H501T";
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setInstitutionType(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(individualCF);
        onboardingRequest.setInstitution(institution);
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);

        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, true, true);
        asserter.execute(() -> {
            stubProduct(product);
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        mockVerifyOnboardingNotFound();
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.assertThat(() -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenValidIndividualCFWithDisallowIndividualOnboarding_shouldThrowInvalidRequestException(UniAsserter asserter) {
        String individualCF = "RSSMRA80A01H501T";
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setOrigin(Origin.IVASS);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(individualCF);
        institution.setOriginId("originId");
        onboardingRequest.setInstitution(institution);

        mockVerifyOnboardingNotFound();
        mockSimpleSearchPOSTAndPersist(asserter);

        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, false, true);
        asserter.execute(() -> stubProduct(product));
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null),
                InvalidRequestException.class);

    }

    @Test
    @RunOnVertxContext
    void onboarding_whenCompanyTaxCodeWithAllowCompanyOnboarding_shouldSucceed(UniAsserter asserter) {
        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        String companyTaxCode = "12345678901";
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setInstitutionType(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(companyTaxCode);
        onboardingRequest.setInstitution(institution);
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);

        // Create product that allows company onboarding
        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, true, true);
        asserter.execute(() -> stubProduct(product));

        mockVerifyOnboardingNotFound();
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.execute(() -> when(userRegistryApi.findByIdUsingGET(any(), any())).thenReturn(Uni.createFrom().item(managerResourceWk)));

        asserter.assertThat(() -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto), Assertions::assertNotNull);

        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class).persist(any(Onboarding.class), any());
            PanacheMock.verify(Onboarding.class, never()).persistOrUpdate(any(List.class));
            PanacheMock.verify(Onboarding.class).find(any(Document.class));
            PanacheMock.verifyNoMoreInteractions(Onboarding.class);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenCompanyTaxCodeWithDisallowCompanyOnboarding_shouldThrowInvalidRequestException(UniAsserter asserter) {
        String companyTaxCode = "12345678901";
        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setOrigin(Origin.IVASS);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(companyTaxCode);
        onboardingRequest.setInstitution(institution);

        mockVerifyOnboardingNotFound();
        mockSimpleSearchPOSTAndPersist(asserter);

        // Create product that disallows company onboarding
        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, true, false);
        asserter.execute(() -> stubProduct(product));
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenAllowManagerAsDelegateWithSameTaxCodeAndSameEmail_shouldSucceed(UniAsserter asserter) {
        String companyTaxCode = "12345678901";

        final UserRequest delegate = UserRequest.builder()
                .name("name_delegate_1")
                .surname("surname_delegate_2")
                .taxCode("taxCode")
                .role(PartyRole.DELEGATE)
                .email("email_manager")
                .build();

        UserRequesterDto userRequesterDto = new UserRequesterDto();
        userRequesterDto.setName("name");
        userRequesterDto.setSurname("surname");
        userRequesterDto.setEmail("test@test.com");

        UserRequester userRequester = UserRequester.builder()
                .userRequestUid(UUID.randomUUID().toString())
                .build();

        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager, delegate);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setOrigin(Origin.SELC);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(companyTaxCode);
        withGeographicData(institution);
        onboardingRequest.setInstitution(institution);
        onboardingRequest.setUserRequester(userRequester);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);

        // Create a product that allows company onboarding
        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, true, true);
        asserter.execute(() -> stubProduct(product));

        // Product-ms flag: same user MANAGER+DELEGATE is allowed for this product
        product.getFeatures().setAllowSameUserManagerAndDelegate(true);

        mockVerifyOnboardingNotFound();
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertThat(() -> onboardingService.onboarding(onboardingRequest, users, null, userRequesterDto), Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenRequiredRecipientCodeAndRecipientCodePresent_shouldSucceed(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        // recipientCode present in billing
        Billing billing = new Billing();
        billing.setRecipientCode("REC123");
        request.setBilling(billing);

        // Product-ms flag: recipientCode is required for this product
        setupPrvHappyPathMocks(request, asserter).getFeatures().setRequiredRecipientCode(true);

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenRequiredRecipientCodeAndRecipientCodeMissing_shouldThrowInvalidRequestException(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        // no billing / recipientCode set on purpose

        // Product-ms flag: recipientCode is required but the request carries none
        setupPrvHappyPathMocks(request, asserter).getFeatures().setRequiredRecipientCode(true);

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                InvalidRequestException.class);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenRequiredRecipientCodeAndRecipientCodeMissingForPT_shouldSucceed(UniAsserter asserter) {
        Onboarding request = createDummyOnboarding();
        request.setProductId(PROD_PAGOPA.getValue());
        Institution institution = request.getInstitution();
        institution.setOrigin(Origin.SELC);
        institution.setInstitutionType(InstitutionType.PT);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        withGeographicData(institution);
        // no billing / recipientCode set on purpose: PT onboarding has no SDI field

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        ProductResponse product = mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        // PT onboarding requires a delegable product; product-ms flag requires the recipient code
        product.getFeatures().setDelegable(true);
        product.getFeatures().setRequiredRecipientCode(true);
        mockVerifyOnboardingNotFound();

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);
    }

    @Test
    @RunOnVertxContext
    void onboarding_whenAllowManagerAsDelegateWithSameTaxCodeAndDifferentEmail_shouldThrowInvalidRequestException(UniAsserter asserter) {
        String companyTaxCode = "12345678901";

        final UserRequest delegate = UserRequest.builder()
                .name("name_delegate_1")
                .surname("surname_delegate_2")
                .taxCode("taxCode")
                .role(PartyRole.DELEGATE)
                .email("email_delegate")
                .build();

        Onboarding onboardingRequest = new Onboarding();
        List<UserRequest> users = List.of(manager, delegate);
        onboardingRequest.setProductId(PROD_IO.getValue());
        Institution institution = dummyInstitution();
        institution.setOrigin(Origin.SELC);
        institution.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        institution.setDescription(DESCRIPTION_FIELD);
        institution.setTaxCode(companyTaxCode);
        onboardingRequest.setInstitution(institution);

        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);

        // Create a product that allows company onboarding
        ProductResponse product = createDummyProduct(PROD_IO.getValue(), false, true, true);
        asserter.execute(() -> stubProduct(product));

        mockVerifyOnboardingNotFound();
        InsuranceCompanyResource insuranceCompanyResource = new InsuranceCompanyResource();
        insuranceCompanyResource.setDescription(DESCRIPTION_FIELD);
        insuranceCompanyResource.setDigitalAddress(DIGITAL_ADDRESS_FIELD);
        when(insuranceCompaniesApi.searchByTaxCodeUsingGET(any())).thenReturn(Uni.createFrom().item(insuranceCompanyResource));

        asserter.assertFailedWith(() -> onboardingService.onboarding(onboardingRequest, users, null, null), InvalidRequestException.class);
    }

    // -------------------------------------------------------------------------
    // deleteOnboardingUser tests
    // -------------------------------------------------------------------------

    @Test
    void deleteOnboardingUser_shouldFailWhenOnboardingNotFound() {
        String onboardingId = "non-existing-id";
        String userId = "some-user-id";
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboardingId))
                .thenReturn(Uni.createFrom().nullItem());

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboardingId, userId)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(ResourceNotFoundException.class);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenWorkflowTypeIsNotUSERS() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenAlreadyDeleted() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.DELETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenDeleteContractFails() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        when(onboardingUtils.ensureSuccessfulDocumentResponse(any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException("Document delete failed", 500)));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(WebApplicationException.class);
    }

    @Test
    void deleteOnboardingUser_shouldSucceed() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        when(onboardingUtils.ensureSuccessfulDocumentResponse(any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().voidItem());

        mockUpdateOnboarding(onboarding.getId(), 1L);

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(1L);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenUserIsOnlyManager() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "actual-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboardingUser_shouldSucceedWhenUserIsBothManagerAndDelegate() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(UUID.randomUUID().toString());
        onboarding.setTenantId("AR");
        onboarding.setProductId("prod-id");
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setSubunitCode("subunitCode");
        institution.setOrigin(Origin.IPA);
        onboarding.setInstitution(institution);

        User manager = new User();
        manager.setId("same-user-id");
        manager.setRole(PartyRole.MANAGER);
        User delegate = new User();
        delegate.setId("same-user-id");
        delegate.setRole(PartyRole.DELEGATE);
        onboarding.setUsers(List.of(manager, delegate));

        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        when(onboardingUtils.ensureSuccessfulDocumentResponse(any(), anyString(), anyString()))
                .thenReturn(Uni.createFrom().voidItem());

        mockUpdateOnboarding(onboarding.getId(), 1L);

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "same-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(1L);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenUserNotFoundInOnboarding() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "non-existing-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenStatusIsNotCompleted() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.PENDING);
        onboarding.setWorkflowType(WorkflowType.USERS);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void deleteOnboardingUser_shouldFailWhenWorkflowTypeIsNull() {
        Onboarding onboarding = createDummyOnboardingWithDelegate();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setWorkflowType(null);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Long> subscriber = onboardingService
                .deleteOnboardingUser(onboarding.getId(), "delegate-user-id")
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    // -------------------------------------------------------------------------
    // triggerDocumentGate tests
    // -------------------------------------------------------------------------

    @Test
    void triggerDocumentGate_shouldFailWhenOnboardingNotFound() {
        String onboardingId = "non-existing-id";
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboardingId))
                .thenReturn(Uni.createFrom().nullItem());

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboardingId)
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(ResourceNotFoundException.class);
    }

    @Test
    void triggerDocumentGate_shouldReturnVoidWhenStatusIsNotRequest() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.PENDING);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
    }

    @Test
    void triggerDocumentGate_shouldFailWhenInstitutionTypeIsNull() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.getInstitution().setInstitutionType(null);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenOriginIsNull() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(null);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenProductIdIsUnknown() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId("unknown-product");
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenProductMsReturns404() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().failure(new ResourceNotFoundException(
                        "Product not found with id: " + PROD_IO.getValue())));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
        assertEquals("No required documents configuration found on product-ms for onboarding " + onboarding.getId(),
                subscriber.getFailure().getMessage());
        verify(documentControllerApi, never()).getAttachments(anyString());
    }

    @Test
    void triggerDocumentGate_shouldFailWhenProductMsReturns500() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().failure(new ClientWebApplicationException(500)));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(WebApplicationException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenNoMandatoryDocumentsConfigured() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        // All documents have required = false
        org.openapi.quarkus.product_json.model.RequiredDocumentResponse doc =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        doc.setId("doc_optional");
        doc.setRequired(false);
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().item(List.of(doc)));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenNoDocumentsUploaded() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        org.openapi.quarkus.product_json.model.RequiredDocumentResponse doc =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        doc.setId("doc_A");
        doc.setRequired(true);
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().item(List.of(doc)));
        when(documentControllerApi.getAttachments(onboarding.getId()))
                .thenReturn(Uni.createFrom().failure(new ClientWebApplicationException(404)));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldFailWhenMandatoryDocumentsIncomplete() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        org.openapi.quarkus.product_json.model.RequiredDocumentResponse docA =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        docA.setId("doc_A");
        docA.setRequired(true);
        org.openapi.quarkus.product_json.model.RequiredDocumentResponse docB =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        docB.setId("doc_B");
        docB.setRequired(true);
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().item(List.of(docA, docB)));
        when(documentControllerApi.getAttachments(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(List.of("doc_A")));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void triggerDocumentGate_shouldTriggerOrchestrationWhenAllMandatoryPresent() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        org.openapi.quarkus.product_json.model.RequiredDocumentResponse docA =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        docA.setId("doc_A");
        docA.setRequired(true);
        org.openapi.quarkus.product_json.model.RequiredDocumentResponse docB =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        docB.setId("doc_B");
        docB.setRequired(true);
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().item(List.of(docA, docB)));
        when(documentControllerApi.getAttachments(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(List.of("doc_A", "doc_B")));
        ReactivePanacheUpdate updateQuery = mock(ReactivePanacheUpdate.class);
        when(Onboarding.update(any(Document.class))).thenReturn(updateQuery);
        when(updateQuery.where("tenantId = ?1 and _id = ?2", "AR", onboarding.getId()))
                .thenReturn(Uni.createFrom().item(1L));
        when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
        verify(orchestrationService).triggerOrchestrationIfEnabled(onboarding.getId(), null);
        assertEquals(OnboardingStatus.REQUEST, onboarding.getStatus());
    }

    @Test
    void triggerDocumentGate_shouldTriggerOrchestrationWhenSupersetPresent() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.REQUESTING);
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        onboarding.getInstitution().setOrigin(Origin.ANAC);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        org.openapi.quarkus.product_json.model.RequiredDocumentResponse docA =
                new org.openapi.quarkus.product_json.model.RequiredDocumentResponse();
        docA.setId("doc_A");
        docA.setRequired(true);
        when(productService.getRequiredDocuments(any(), any(), any()))
                .thenReturn(Uni.createFrom().item(List.of(docA)));
        // Present attachments contain the mandatory doc PLUS extra ones
        when(documentControllerApi.getAttachments(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(List.of("doc_A", "doc_extra_1", "doc_extra_2")));
        ReactivePanacheUpdate updateQuery = mock(ReactivePanacheUpdate.class);
        when(Onboarding.update(any(Document.class))).thenReturn(updateQuery);
        when(updateQuery.where("tenantId = ?1 and _id = ?2", "AR", onboarding.getId()))
                .thenReturn(Uni.createFrom().item(1L));
        when(orchestrationService.triggerOrchestrationIfEnabled(any(), any()))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
        verify(orchestrationService).triggerOrchestrationIfEnabled(onboarding.getId(), null);
        assertEquals(OnboardingStatus.REQUEST, onboarding.getStatus());
    }

    @Test
    void triggerDocumentGate_shouldBeIdempotentOnSecondCall() {
        Onboarding onboarding = createDummyOnboarding();
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        PanacheMock.mock(Onboarding.class);
        when(Onboarding.findById(onboarding.getId()))
                .thenReturn(Uni.createFrom().item(onboarding));

        UniAssertSubscriber<Void> subscriber = onboardingService
                .triggerDocumentGate(onboarding.getId())
                .subscribe()
                .withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted();
        verifyNoInteractions(productService);
        verifyNoInteractions(orchestrationService);
    }

    @Test
    @RunOnVertxContext
    void onboarding_setsStatusRequestingAndSkipsOrchestration_whenRequiredDocumentsEnabled(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);
        stubDecisionWithRequiredDocuments(asserter);

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> {
            String expectedRequest = new org.openapi.quarkus.product_json.model.OnboardingDecisionRequest()
                            .institutionType(org.openapi.quarkus.product_json.model.InstitutionType.PRV)
                            .origin(org.openapi.quarkus.product_json.model.Origin.PDND_INFOCAMERE)
                            .channel(org.openapi.quarkus.product_json.model.OnboardingChannel.SELF_SERVICE)
                            .aggregator(false).toString();
            verify(productService).getOnboardingDecision(eq(PROD_PAGOPA.getValue()),
                    argThat(sent -> expectedRequest.equals(sent.toString())), nullable(String.class));
            // REQUESTING skips orchestration; resolved users are included in the single persist.
            assertOnboardingBranching(OnboardingStatus.REQUESTING, 0);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_setsStatusRequestAndTriggersOrchestration_whenRequiredDocumentsDisabled(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);


        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> assertOnboardingBranching(OnboardingStatus.REQUEST, 1));
    }

    @Test
    @RunOnVertxContext
    void onboarding_fails_whenProductDecisionIsUnavailable(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);

        asserter.execute(() -> {
            doReturn(Uni.createFrom().failure(new WebApplicationException("product-ms down")))
                    .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        });

        asserter.assertFailedWith(() -> onboardingService.onboarding(request, List.of(manager), null,
                newUserRequesterDto()), WebApplicationException.class);
        asserter.execute(() -> {
            PanacheMock.verify(Onboarding.class, never()).persist(any(Onboarding.class), any());
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_setsStatusRequest_whenRequiredDocumentsFeatureIsDisabled(UniAsserter asserter) throws Exception {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);
        stubDecisionWithRequiredDocuments(asserter);
        java.lang.reflect.Field featureFlag = OnboardingServiceDefault.class
                .getDeclaredField("requiredDocumentsEnabled");
        featureFlag.setAccessible(true);
        asserter.execute(() -> setField(featureFlag, false));

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> {
            setField(featureFlag, true);
            assertOnboardingBranching(OnboardingStatus.REQUEST, 1);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_usesDefaultExpiration_whenDecisionHasNoExpirationDays(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);
        asserter.execute(() -> {
            doAnswer(invocation -> productMsDecision(invocation.getArgument(0), invocation.getArgument(1))
                    .map(decision -> decision.expirationDays(null)))
                    .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        });

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> {
            ArgumentCaptor<Onboarding> captor = ArgumentCaptor.forClass(Onboarding.class);
            PanacheMock.verify(Onboarding.class).persist(captor.capture(), any());
            LocalDateTime expiringDate = captor.getValue().getExpiringDate();
            assertTrue(expiringDate.isAfter(LocalDateTime.now().plusDays(29)));
            assertTrue(expiringDate.isBefore(LocalDateTime.now().plusDays(31)));
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_setsStatusRequesting_whenRequiredDocumentsAreEnabledForTheTenant(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        setupPrvHappyPathMocks(request, asserter);
        stubDecisionWithRequiredDocuments(asserter);
        asserter.execute(() -> setRequiredDocumentsTenants(Optional.of(List.of(" ar", "XX"))));

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> {
            setRequiredDocumentsTenants(Optional.empty());
            assertOnboardingBranching(OnboardingStatus.REQUESTING, 0);
        });
    }

    @Test
    @RunOnVertxContext
    void onboarding_setsStatusRequest_whenRequiredDocumentsAreNotEnabledForTheTenant(UniAsserter asserter) {
        Onboarding request = buildPrvOnboardingRequest();
        request.setTenantId("PNPG");
        setupPrvHappyPathMocks(request, asserter);
        stubDecisionWithRequiredDocuments(asserter);
        asserter.execute(() -> {
            when(tenantContext.requiredTenantId()).thenReturn("PNPG");
            when(tenantContext.getTenantId()).thenReturn("PNPG");
            setRequiredDocumentsTenants(Optional.of(List.of("AR")));
        });

        asserter.assertThat(() -> onboardingService.onboarding(request, List.of(manager), null, newUserRequesterDto()),
                Assertions::assertNotNull);

        asserter.execute(() -> {
            setRequiredDocumentsTenants(Optional.empty());
            assertOnboardingBranching(OnboardingStatus.REQUEST, 1);
        });
    }

    private void setRequiredDocumentsTenants(Optional<List<String>> tenants) {
        try {
            java.lang.reflect.Field field = OnboardingServiceDefault.class.getDeclaredField("requiredDocumentsTenants");
            field.setAccessible(true);
            field.set(io.quarkus.arc.ClientProxy.unwrap(onboardingService), tenants);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void setField(java.lang.reflect.Field field, boolean value) {
        try {
            field.setBoolean(io.quarkus.arc.ClientProxy.unwrap(onboardingService), value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private void stubDecisionWithRequiredDocuments(UniAsserter asserter) {
        asserter.execute(() -> {
            doAnswer(invocation -> productMsDecision(invocation.getArgument(0),
                    invocation.getArgument(1)).map(decision -> decision.requiredDocuments(List.of(
                            new org.openapi.quarkus.product_json.model.RequiredDocumentResponse()
                                    .id("doc").required(true)))))
                    .when(productService).getOnboardingDecision(anyString(), any(), nullable(String.class));
        });
    }

    private void assertOnboardingBranching(OnboardingStatus expectedStatus, int expectedOrchestrationInvocations) {
        ArgumentCaptor<Onboarding> captor = ArgumentCaptor.forClass(Onboarding.class);
        PanacheMock.verify(Onboarding.class).persist(captor.capture(), any());
        assertEquals(expectedStatus, captor.getValue().getStatus(),
                "Unexpected status on the persisted onboarding for the feature-flag branching");
        verify(orchestrationService, times(expectedOrchestrationInvocations)).triggerOrchestrationIfEnabled(any(), any());
    }

    private Onboarding buildPrvOnboardingRequest() {
        Onboarding request = createDummyOnboarding();
        request.setProductId(PROD_PAGOPA.getValue());

        Institution institution = request.getInstitution();
        institution.setOrigin(Origin.PDND_INFOCAMERE);
        institution.setInstitutionType(InstitutionType.PRV);
        institution.setDescription("name");
        institution.setDigitalAddress("pec");
        institution.setAtecoCodes(List.of("01.11.00"));
        return request;
    }

    private UserRequesterDto newUserRequesterDto() {
        UserRequesterDto dto = new UserRequesterDto();
        dto.setName("name");
        dto.setSurname("surname");
        dto.setEmail("test@test.com");
        return dto;
    }

    private ProductResponse setupPrvHappyPathMocks(Onboarding request, UniAsserter asserter) {
        mockPersistOnboarding(asserter);
        mockSimpleSearchPOSTAndPersist(asserter);
        ProductResponse product = mockSimpleProductValidAssert(request.getProductId(), false, asserter, false, true);
        mockVerifyOnboardingNotFound();

        PDNDBusinessResource pdndBusinessResource = new PDNDBusinessResource();
        pdndBusinessResource.setBusinessName("name");
        pdndBusinessResource.setDigitalAddress("pec");
        pdndBusinessResource.setAtecoCodes(List.of("01.11.00"));

        when(infocamerePdndApi.institutionPdndByTaxCodeUsingGET(any()))
                .thenReturn(Uni.createFrom().item(pdndBusinessResource));

        asserter.execute(() -> {
            when(userRegistryApi.updateUsingPATCH(any(), any()))
                    .thenReturn(Uni.createFrom().item(Response.noContent().build()));
            when(userRegistryApi.findByIdUsingGET(any(), any()))
                    .thenReturn(Uni.createFrom().item(managerResourceWk));
        });
        return product;
    }

    @Nested
    class StripFileExtensionTest {

        private String invokeStripFileExtension(String name) throws Exception {
            java.lang.reflect.Method method = OnboardingServiceDefault.class
                    .getDeclaredMethod("stripFileExtension", String.class);
            method.setAccessible(true);
            return (String) method.invoke(onboardingService, name);
        }

        @Test
        void stripFileExtension_shouldReturnNull_whenNameIsNull() throws Exception {
            assertNull(invokeStripFileExtension(null));
        }

        @Test
        void stripFileExtension_shouldRemoveExtension_whenNameHasExtension() throws Exception {
            assertEquals("statuto", invokeStripFileExtension("statuto.pdf"));
        }

        @Test
        void stripFileExtension_shouldRemoveOnlyLastExtension_whenNameHasMultipleDots() throws Exception {
            assertEquals("archive.tar", invokeStripFileExtension("archive.tar.gz"));
        }

        @Test
        void stripFileExtension_shouldRemoveExtension_whenNameContainsPathSeparator() throws Exception {
            assertEquals("folder/statuto", invokeStripFileExtension("folder/statuto.pdf"));
            assertEquals("folder\\statuto", invokeStripFileExtension("folder\\statuto.pdf"));
        }

        @Test
        void stripFileExtension_shouldReturnSameName_whenNameHasNoExtension() throws Exception {
            assertEquals("statuto", invokeStripFileExtension("statuto"));
        }

        @Test
        void stripFileExtension_shouldReturnSameName_whenNameIsHiddenFileWithoutExtension() throws Exception {
            assertEquals(".hidden", invokeStripFileExtension(".hidden"));
        }
    }

}
