package it.pagopa.selfcare.onboarding.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.microsoft.azure.functions.ExecutionContext;
import com.mongodb.client.result.UpdateResult;
import io.quarkus.mongodb.panache.common.PanacheUpdate;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import it.pagopa.selfcare.onboarding.common.*;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import it.pagopa.selfcare.onboarding.dto.OnboardingAggregateOrchestratorInput;
import it.pagopa.selfcare.onboarding.entity.*;
import it.pagopa.selfcare.onboarding.entity.Billing;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.impl.CompletionServiceImpl;

import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.resteasy.core.ServerResponse;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.openapi.quarkus.core_json.api.DelegationApi;
import org.openapi.quarkus.core_json.api.InstitutionApi;
import org.openapi.quarkus.core_json.model.*;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ContractTemplateConfig;
import org.openapi.quarkus.product_json.model.ContractType;
import org.openapi.quarkus.product_json.model.OnboardingType;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.RoleMapping;
import org.openapi.quarkus.party_registry_proxy_json.api.AooApi;
import org.openapi.quarkus.party_registry_proxy_json.api.InfocamereApi;
import org.openapi.quarkus.party_registry_proxy_json.api.NationalRegistriesApi;
import org.openapi.quarkus.party_registry_proxy_json.api.UoApi;
import org.openapi.quarkus.party_registry_proxy_json.model.AOOResource;
import org.openapi.quarkus.party_registry_proxy_json.model.InstitutionResource;
import org.openapi.quarkus.party_registry_proxy_json.model.UOResource;
import org.openapi.quarkus.user_registry_json.api.UserApi;
import org.openapi.quarkus.user_registry_json.model.UserResource;
import org.openapi.quarkus.user_registry_json.model.WorkContactResource;

import java.time.LocalDateTime;
import java.util.*;
import java.util.logging.Logger;

import static it.pagopa.selfcare.onboarding.common.ProductId.PROD_CED;
import static it.pagopa.selfcare.onboarding.service.OnboardingService.USERS_FIELD_LIST;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@QuarkusTest
public class CompletionServiceDefaultTest {

    private static final String INSTITUTION_ORIGIN_FIELD = "institution.origin";
    private static final String INSTITUTION_ORIGIN_ID_FIELD = "institution.originId";
    private static final String INSTITUTION_TAX_CODE_FIELD = "institution.taxCode";
    private static final String INSTITUTION_SUBUNIT_CODE_FIELD = "institution.subunitCode";
    private static final String INSTITUTION_TYPE_FIELD = "institution.institutionType";

    @Inject
    CompletionServiceImpl completionServiceDefault;

    @Inject
    ObjectMapper configuredObjectMapper;

    @InjectMock
    OnboardingRepository onboardingRepository;
    @InjectMock
    NotificationService notificationService;
    @InjectMock
    ProductService productService;

    @RestClient
    @InjectMock
    InstitutionApi institutionApi;
    @RestClient
    @InjectMock
    org.openapi.quarkus.user_json.api.UserApi userControllerApi;
    @RestClient
    @InjectMock
    UserApi userRegistryApi;
    @RestClient
    @InjectMock
    AooApi aooApi;
    @RestClient
    @InjectMock
    UoApi uoApi;
    @RestClient
    @InjectMock
    org.openapi.quarkus.party_registry_proxy_json.api.InstitutionApi institutionRegistryProxyApi;
    @RestClient
    @InjectMock
    DelegationApi delegationApi;
    @RestClient
    @InjectMock
    org.openapi.quarkus.user_json.api.InstitutionApi userInstitutionApi;
    @RestClient
    @InjectMock
    InfocamereApi infocamereApi;
    @RestClient
    @InjectMock
    NationalRegistriesApi nationalRegistriesApi;
    @InjectMock
    DocumentService documentService;

    final String productId = "productId";
    private static final UserResource userResource;

    private OnboardingMapper onboardingMapper;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setup() {
        onboardingMapper = mock(OnboardingMapper.class);
        objectMapper = mock(ObjectMapper.class);
    }

    static {
        userResource = new UserResource();
        userResource.setId(UUID.randomUUID());
        Map<String, WorkContactResource> map = new HashMap<>();
        userResource.setWorkContacts(map);
    }

    @Nested
    @TestProfile(CompletionServiceDefaultTest.UserMSProfile.class)
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class UserMSProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("onboarding-functions.persist-users.active", "true");
        }
    }

    // TEMPORARY SELC-9929: remove these tests with the flag and check when institution-ms supports
    // multiple institution types per product.
    @Nested
    @TestProfile(CompletionServiceDefaultTest.SkipPersistOnExistingRtpOnboardingProfile.class)
    class SkipPersistOnExistingRtpOnboardingProfileTests {

        @Test
        void persistOnboarding_skipsWhenCompletedRtpOnboardingHasDifferentInstitutionType() {
            // TEMPORARY: verifies the enabled flag skips institution-ms persistence for a different completed type.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            Onboarding completedPsp = createRtpOnboarding("completed-psp", InstitutionType.PSP);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of(completedPsp));

            completionServiceDefault.persistOnboarding(onboarding);

            verify(onboardingRepository).findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp");
            verify(institutionApi, never()).onboardingInstitutionUsingPOST(any(), any());
            verify(documentService, never()).getDocumentByOnboardingIdOrNull(any());
        }

        @Test
        void persistOnboarding_persistsWhenCompletedRtpOnboardingHasSameInstitutionType() {
            // TEMPORARY: verifies a completed onboarding of the same type does not trigger the skip.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            Onboarding completedTsp = createRtpOnboarding("completed-tsp", InstitutionType.TSP);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of(completedTsp));

            persistAndVerify(onboarding);

            verify(onboardingRepository).findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp");
        }

        @Test
        void persistOnboarding_persistsWhenThereIsNoCompletedRtpOnboarding() {
            // TEMPORARY: verifies the enabled flag preserves persistence when no completed onboarding matches.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of());

            persistAndVerify(onboarding);
        }

        @Test
        void persistOnboarding_persistsOtherProductsWithoutCheckingForExistingRtpOnboarding() {
            // TEMPORARY: verifies the enabled flag affects only prod-rtp.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            onboarding.setProductId("another-product");

            persistAndVerify(onboarding);

            verify(onboardingRepository, never()).findByFilters(any(), any(), any(), any(), any());
        }

        private void persistAndVerify(Onboarding onboarding) {
            when(documentService.getDocumentByOnboardingIdOrNull(onboarding.getId())).thenReturn(null);
            when(institutionApi.onboardingInstitutionUsingPOST(any(), any()))
                    .thenReturn(new InstitutionResponse());

            completionServiceDefault.persistOnboarding(onboarding);

            verify(institutionApi).onboardingInstitutionUsingPOST(any(), any());
        }

        @Test
        void persistUsers_skipsWhenCompletedRtpOnboardingHasDifferentInstitutionType() {
            // TEMPORARY SELC-9932: verifies the enabled flag skips user-ms calls for a different completed type.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            createDummyUser(onboarding);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of(createRtpOnboarding("completed-psp", InstitutionType.PSP)));

            completionServiceDefault.persistUsers(onboarding);

            verifyNoInteractions(userControllerApi);
            verify(productService, never()).getProduct(any());
        }

        @Test
        void persistUsers_createsUsersWhenCompletedRtpOnboardingHasSameInstitutionType() {
            // TEMPORARY SELC-9932: verifies a completed onboarding of the same type does not trigger the skip.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            createDummyUser(onboarding);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of(createRtpOnboarding("completed-tsp", InstitutionType.TSP)));

            persistUsersAndVerify(onboarding);
        }

        @Test
        void persistUsers_createsUsersWhenThereIsNoCompletedRtpOnboarding() {
            // TEMPORARY SELC-9932: verifies the enabled flag preserves user creation when nothing matches.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            createDummyUser(onboarding);
            when(onboardingRepository.findByFilters("tax-code", null, "SELC", "origin-id", "prod-rtp"))
                    .thenReturn(List.of());

            persistUsersAndVerify(onboarding);
        }

        @Test
        void persistUsers_createsUsersForOtherProductsWithoutCheckingForExistingRtpOnboarding() {
            // TEMPORARY SELC-9932: verifies the enabled flag affects only prod-rtp.
            Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
            onboarding.setProductId("another-product");
            createDummyUser(onboarding);

            persistUsersAndVerify(onboarding);

            verify(onboardingRepository, never()).findByFilters(any(), any(), any(), any(), any());
        }

        private void persistUsersAndVerify(Onboarding onboarding) {
            when(userControllerApi.createUserByUserId(any(), any())).thenReturn(new ServerResponse(null, 200, null));
            when(productService.getProduct(any())).thenReturn(createProductWithRoleMapping(false));

            try (TenantContext.Scope ignored = TenantContext.open("AR")) {
                completionServiceDefault.persistUsers(onboarding);
            }

            verify(userControllerApi).createUserByUserId(any(), any());
        }
    }

    public static class SkipPersistOnExistingRtpOnboardingProfile implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("onboarding-functions.skip-persist-on-existing-rtp-onboarding", "true");
        }
    }

    @Test
    void createInstitutionWithExistingInstitutionId() {
        // given
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setId("id");
        institution.setInstitutionType(InstitutionType.PSP);
        institution.setOrigin(Origin.SELC);
        onboarding.setInstitution(institution);

        // when
        String result = inTenant("AR", () -> completionServiceDefault.createInstitutionAndPersistInstitutionId(onboarding));

        // then
        assertEquals(result, onboarding.getInstitution().getId());
        assertFalse(result.isEmpty());
    }

    @Test
    void createInstitutionAndPersistInstitutionIsNull() {
        // given
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PSP);
        institution.setOrigin(Origin.SELC);
        onboarding.setInstitution(institution);
        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        InstitutionsResponse institutionsResponse = new InstitutionsResponse();

        when(institutionApi.getInstitutionsUsingGET(any(), any(), any(), any(), any(), any()))
                .thenReturn(institutionsResponse);

        when(institutionApi.createInstitutionUsingPOST(any()))
                .thenReturn(institutionResponse);

        WebApplicationException e = mock(WebApplicationException.class);
        when(e.getResponse()).thenReturn(Response.status(404).build());

        when(institutionRegistryProxyApi.findInstitutionUsingGET(any(), any(), any())).thenThrow(e);

        PanacheUpdate panacheUpdateMock = mock(PanacheUpdate.class);
        when(onboardingRepository.update("institution.id = ?1 and updatedAt = ?2 ", any(), any()))
                .thenReturn(panacheUpdateMock);

        // when
        String result = inTenant("AR", () -> completionServiceDefault.createInstitutionAndPersistInstitutionId(onboarding));

        // then
        verify(institutionApi, times(1)).getInstitutionsUsingGET(any(), any(), any(), any(), any(), any());
        verify(institutionApi, times(1)).createInstitutionUsingPOST(any());
        assertEquals(result, institutionResponse.getId());
    }

    @Test
    void createInstitutionAndPersistInstitutionId_foundInstitution() {
        Onboarding onboarding = createOnboarding();

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);
    }

    @Test
    void createOrRetrieveInstitutionSuccess() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());
        // Verify that updateInstitutionUsingPUT is not called when rea, businessRegisterPlace and shareCapital are not set
        verify(institutionApi, never()).updateInstitutionUsingPUT(any(), any());
    }

    @Test
    void createOrRetrieveInstitutionSuccess_withReaField_shouldUpdateInstitution() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        institution.setRea("REA123");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());

        ArgumentCaptor<InstitutionPut> captor = ArgumentCaptor.forClass(InstitutionPut.class);
        verify(institutionApi, times(1)).updateInstitutionUsingPUT(eq("actual-id"), captor.capture());
        assertEquals("REA123", captor.getValue().getRea());
        assertNull(captor.getValue().getBusinessRegisterPlace());
        assertNull(captor.getValue().getShareCapital());
    }

    @Test
    void createOrRetrieveInstitutionSuccess_withBusinessRegisterPlace_shouldUpdateInstitution() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        institution.setBusinessRegisterPlace("Milano");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());

        ArgumentCaptor<InstitutionPut> captor = ArgumentCaptor.forClass(InstitutionPut.class);
        verify(institutionApi, times(1)).updateInstitutionUsingPUT(eq("actual-id"), captor.capture());
        assertEquals("Milano", captor.getValue().getBusinessRegisterPlace());
        assertNull(captor.getValue().getRea());
        assertNull(captor.getValue().getShareCapital());
    }

    @Test
    void createOrRetrieveInstitutionSuccess_withShareCapital_shouldUpdateInstitution() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        institution.setShareCapital("10000");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());

        ArgumentCaptor<InstitutionPut> captor = ArgumentCaptor.forClass(InstitutionPut.class);
        verify(institutionApi, times(1)).updateInstitutionUsingPUT(eq("actual-id"), captor.capture());
        assertEquals("10000", captor.getValue().getShareCapital());
        assertNull(captor.getValue().getRea());
        assertNull(captor.getValue().getBusinessRegisterPlace());
    }

    @Test
    void createOrRetrieveInstitutionSuccess_withSupportEmail_shouldUpdateInstitution() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        institution.setSupportEmail("support@test.it");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());

        ArgumentCaptor<InstitutionPut> captor = ArgumentCaptor.forClass(InstitutionPut.class);
        verify(institutionApi, times(1)).updateInstitutionUsingPUT(eq("actual-id"), captor.capture());
        assertEquals("support@test.it", captor.getValue().getSupportEmail());
        assertNull(captor.getValue().getRea());
        assertNull(captor.getValue().getBusinessRegisterPlace());
        assertNull(captor.getValue().getShareCapital());
    }

    @Test
    void createOrRetrieveInstitutionSuccess_withAllFields_shouldUpdateInstitution() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        institution.setRea("REA123");
        institution.setBusinessRegisterPlace("Milano");
        institution.setShareCapital("10000");
        institution.setSupportEmail("support@test.it");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        institutionResponse.setId("actual-id");
        response.setInstitutions(List.of(institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse serviceResponse = inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        assertNotNull(serviceResponse);
        assertEquals("actual-id", serviceResponse.getId());

        ArgumentCaptor<InstitutionPut> captor = ArgumentCaptor.forClass(InstitutionPut.class);
        verify(institutionApi, times(1)).updateInstitutionUsingPUT(eq("actual-id"), captor.capture());
        assertEquals("REA123", captor.getValue().getRea());
        assertEquals("Milano", captor.getValue().getBusinessRegisterPlace());
        assertEquals("10000", captor.getValue().getShareCapital());
        assertEquals("support@test.it", captor.getValue().getSupportEmail());
    }

    @Test
    void createOrRetrieveInstitutionFailure() {
        Onboarding onboarding = createOnboarding();
        Institution institution = new Institution();
        institution.setId("actual-id");
        institution.setTaxCode("123");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        InstitutionResponse institutionResponse = new InstitutionResponse();
        response.setInstitutions(List.of(institutionResponse, institutionResponse));

        when(institutionApi.getInstitutionsUsingGET(institution.getTaxCode(), null, null, null, null, null))
                .thenReturn(response);

        assertThrows(GenericOnboardingException.class, () -> inTenant("AR", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding)));
    }

    void mockOnboardingUpdateAndExecuteCreateInstitution(Onboarding onboarding) {
        PanacheUpdate panacheUpdateMock = mock(PanacheUpdate.class);
        when(panacheUpdateMock.where("_id", onboarding.getId()))
                .thenReturn(Long.valueOf(1));
        when(onboardingRepository.update("institution.id = ?1 and updatedAt = ?2 ", any(), any()))
                .thenReturn(panacheUpdateMock);

        inTenant("AR", () -> completionServiceDefault.createInstitutionAndPersistInstitutionId(onboarding));

        verify(onboardingRepository, times(1))
                .update("institution.id = ?1 and updatedAt = ?2 ", any(), any());
    }

    @Test
    void persistUpadatedAt() {
        Onboarding onboarding = createOnboarding();

        PanacheUpdate panacheUpdateMock = mock(PanacheUpdate.class);
        when(panacheUpdateMock.where("_id", onboarding.getId()))
                .thenReturn(Long.valueOf(1));
        when(onboardingRepository.update("activatedAt.id = ?1 and updatedAt = ?2 ", any(), any()))
                .thenReturn(panacheUpdateMock);

        completionServiceDefault.persistActivatedAt(onboarding);

        verify(onboardingRepository, times(1))
                .update("activatedAt = ?1 and updatedAt = ?2 ", any(), any());
    }

    @Test
    void rejectOutdatedOnboardings() {

        Onboarding onboarding = createOnboarding();
        onboarding.setId("currentOnboardingId");
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setOrigin(Origin.IPA);

        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.rejectOutdatedOnboardings(onboarding);
        }

        ArgumentCaptor<org.bson.Document> queryCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        ArgumentCaptor<org.bson.Document> updateCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateMany(queryCaptor.capture(), updateCaptor.capture());

        org.bson.Document query = queryCaptor.getValue();
        assertEquals(onboarding.getProductId(), query.getString("productId"));
        assertEquals("IPA", query.getString(INSTITUTION_ORIGIN_FIELD));
        assertEquals("originId", query.getString(INSTITUTION_ORIGIN_ID_FIELD));
        assertNull(query.getString(INSTITUTION_TYPE_FIELD));
        assertEquals(new org.bson.Document("$ne", "currentOnboardingId"), query.get("_id"));

        org.bson.Document statusQuery = query.get("status", org.bson.Document.class);
        assertEquals(List.of("PENDING", "TOBEVALIDATED"), statusQuery.getList("$in", String.class));

        org.bson.Document setDoc = updateCaptor.getValue().get("$set", org.bson.Document.class);
        assertEquals("REJECTED", setDoc.getString("status"));
        assertNotNull(setDoc.get("updatedAt"));
    }

    @Test
    void overridePendingOnboardings_withoutSubunitCode() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setTaxCode("12345678901");
        onboarding.getInstitution().setOrigin(Origin.IPA);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setSubunitCode(null);

        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);
      UpdateResult updateResult = mock(UpdateResult.class);
      when(mongoCollection.updateMany(any(org.bson.Document.class), any(org.bson.Document.class)))
                .thenReturn(updateResult);

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.overridePendingOnboardings(onboarding);
        }

        ArgumentCaptor<org.bson.Document> queryCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        ArgumentCaptor<org.bson.Document> updateCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateMany(queryCaptor.capture(), updateCaptor.capture());

        org.bson.Document query = queryCaptor.getValue();
        assertEquals("12345678901", query.getString(INSTITUTION_TAX_CODE_FIELD));
        assertEquals("IPA", query.getString(INSTITUTION_ORIGIN_FIELD));
        assertEquals("originId", query.getString(INSTITUTION_ORIGIN_ID_FIELD));
        assertEquals(onboarding.getProductId(), query.getString("productId"));
        assertNotNull(query.get("_id"));
        assertNotNull(query.get("status"));
        assertNull(query.getString(INSTITUTION_SUBUNIT_CODE_FIELD));
        assertNull(query.getString(INSTITUTION_TYPE_FIELD));

        org.bson.Document update = updateCaptor.getValue();
        org.bson.Document setDoc = update.get("$set", org.bson.Document.class);
        assertEquals("OVERRIDDEN", setDoc.getString("status"));
        assertNotNull(setDoc.get("updatedAt"));
    }

    @Test
    void rejectOutdatedOnboardings_withInstitutionType() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("currentOnboardingId");
        onboarding.getInstitution().setOrigin(Origin.IPA);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setInstitutionType(InstitutionType.TSP);

        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.rejectOutdatedOnboardings(onboarding);
        }

        ArgumentCaptor<org.bson.Document> queryCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateMany(queryCaptor.capture(), any(org.bson.Document.class));

        assertEquals("TSP", queryCaptor.getValue().getString(INSTITUTION_TYPE_FIELD));
    }

    @Test
    void overridePendingOnboardings_withSubunitCode() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setTaxCode("12345678901");
        onboarding.getInstitution().setOrigin(Origin.IPA);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setSubunitCode("SUB001");
        onboarding.getInstitution().setInstitutionType(InstitutionType.TSP);

        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);
      UpdateResult updateResult = mock(UpdateResult.class);
      when(mongoCollection.updateMany(any(org.bson.Document.class), any(org.bson.Document.class)))
                .thenReturn(updateResult);

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.overridePendingOnboardings(onboarding);
        }

        ArgumentCaptor<org.bson.Document> queryCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateMany(queryCaptor.capture(), any(org.bson.Document.class));

        org.bson.Document query = queryCaptor.getValue();
        assertEquals("12345678901", query.getString(INSTITUTION_TAX_CODE_FIELD));
        assertEquals("IPA", query.getString(INSTITUTION_ORIGIN_FIELD));
        assertEquals("originId", query.getString(INSTITUTION_ORIGIN_ID_FIELD));
        assertEquals(onboarding.getProductId(), query.getString("productId"));
        assertEquals("SUB001", query.getString(INSTITUTION_SUBUNIT_CODE_FIELD));
        assertEquals("TSP", query.getString(INSTITUTION_TYPE_FIELD));
    }

    @Test
    void overridePendingOnboardings_contractUpdate_overridesOnlyRelatedPendingUpdates() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        onboarding.setReferenceOnboardingId("adhesionId");
        onboarding.setWorkflowType(WorkflowType.CONTRACT_UPDATE);
        onboarding.getInstitution().setInstitutionType(InstitutionType.TSP);

        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.overridePendingOnboardings(onboarding);
        }

        ArgumentCaptor<org.bson.Document> queryCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        ArgumentCaptor<org.bson.Document> updateCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateMany(queryCaptor.capture(), updateCaptor.capture());
        org.bson.Document query = queryCaptor.getValue();
        assertEquals("adhesionId", query.getString("referenceOnboardingId"));
        assertEquals("CONTRACT_UPDATE", query.getString("workflowType"));
        assertEquals(new org.bson.Document("$ne", "updateId"), query.get("_id"));
        assertEquals(new org.bson.Document("$in", List.of("REQUEST", "PENDING")), query.get("status"));
        assertEquals("TSP", query.getString(INSTITUTION_TYPE_FIELD));
        assertNull(query.get(INSTITUTION_TAX_CODE_FIELD));
        assertEquals("OVERRIDDEN", updateCaptor.getValue().get("$set", org.bson.Document.class).getString("status"));
    }

    @Test
    void syncProductUsers() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        onboarding.getInstitution().setId("institutionId");
        onboarding.getInstitution().setDescription("description");
        onboarding.getInstitution().setParentDescription("root");
        User user = new User();
        user.setId("userId");
        user.setRole(PartyRole.DELEGATE);
        user.setProductRole("admin");
        user.setUserMailUuid("mailUuid");
        onboarding.setUsers(List.of(user));
        when(userInstitutionApi.updateProductUsers(any(), any(), any())).thenReturn(Response.noContent().build());

        completionServiceDefault.syncProductUsers(onboarding);

        ArgumentCaptor<org.openapi.quarkus.user_json.model.UpdateProductUsersDto> captor =
                ArgumentCaptor.forClass(org.openapi.quarkus.user_json.model.UpdateProductUsersDto.class);
        verify(userInstitutionApi).updateProductUsers(eq("institutionId"), eq(productId), captor.capture());
        assertEquals("description", captor.getValue().getInstitutionDescription());
        assertEquals("root", captor.getValue().getInstitutionRootName());
        assertEquals("updateId", captor.getValue().getTokenId());
        org.openapi.quarkus.user_json.model.ProductUser productUser = captor.getValue().getUsers().get(0);
        assertEquals("userId", productUser.getUserId());
        assertEquals("DELEGATE", productUser.getRole());
        assertEquals(List.of("admin"), productUser.getProductRoles());
        assertEquals("mailUuid", productUser.getUserMailUuid());
    }

    @Test
    void syncProductUsers_shouldThrowWhenResponseIsNotSuccessful() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setId("institutionId");
        when(userInstitutionApi.updateProductUsers(any(), any(), any())).thenReturn(Response.serverError().build());

        assertThrows(GenericOnboardingException.class, () -> completionServiceDefault.syncProductUsers(onboarding));
    }

    @Test
    void activateContract() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        when(documentService.activateContract("updateId")).thenReturn(Response.ok().build());

        completionServiceDefault.activateContract(onboarding);

        verify(documentService).activateContract("updateId");
    }

    @Test
    void activateContract_shouldThrowWhenResponseIsNotSuccessful() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        when(documentService.activateContract("updateId")).thenReturn(Response.status(404).build());

        assertThrows(GenericOnboardingException.class, () -> completionServiceDefault.activateContract(onboarding));
    }

    @Test
    void clearContractUpdateRequired_shouldUpdateAdhesionOnceWithActivatedAt() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        onboarding.setReferenceOnboardingId("adhesionId");
        LocalDateTime activatedAt = LocalDateTime.of(2026, 1, 1, 10, 0);
        Onboarding persisted = new Onboarding();
        persisted.setActivatedAt(activatedAt);
        when(onboardingRepository.findByIdOptional("updateId")).thenReturn(Optional.of(persisted));
        com.mongodb.client.MongoCollection mongoCollection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(mongoCollection);

        completionServiceDefault.clearContractUpdateRequired(onboarding);

        ArgumentCaptor<org.bson.Document> updateCaptor = ArgumentCaptor.forClass(org.bson.Document.class);
        verify(mongoCollection, times(1)).updateOne(
                eq(new org.bson.Document("_id", "adhesionId").append("contractUpdateRequired", true)), updateCaptor.capture());
        assertEquals(
                new org.bson.Document("$set", new org.bson.Document("contractUpdateRequired", false).append("updatedAt", activatedAt)),
                updateCaptor.getValue());
    }

    @Test
    void clearContractUpdateRequired_shouldThrowWhenActivatedAtIsMissing() {
        Onboarding onboarding = createOnboarding();
        onboarding.setId("updateId");
        when(onboardingRepository.findByIdOptional("updateId")).thenReturn(Optional.of(new Onboarding()));

        assertThrows(GenericOnboardingException.class, () -> completionServiceDefault.clearContractUpdateRequired(onboarding));
        verify(onboardingRepository, never()).mongoCollection();
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreateSaAnac() {
        Onboarding onboarding = createOnboarding();

        Institution institutionSa = new Institution();
        institutionSa.setTaxCode("taxCode");
        institutionSa.setInstitutionType(InstitutionType.SA);
        institutionSa.setOrigin(Origin.ANAC);
        onboarding.setInstitution(institutionSa);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromAnacUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreateAsIvassWithTaxCode() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setInstitutionType(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromIvassUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreateAsIvassWithOrigin() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        institution.setOriginId("originId");
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(null, null, Origin.IVASS.getValue(), "originId", null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromIvassUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreatePgAde() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setInstitutionType(InstitutionType.PG);
        institution.setOrigin(Origin.ADE);
        onboarding.setInstitution(institution);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromInfocamereUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreatePaAOO() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        institution.setSubunitType(InstitutionPaSubunitType.AOO);
        institution.setSubunitCode("code");
        institution.setRea("REA123");
        institution.setShareCapital("10000");
        institution.setBusinessRegisterPlace("Milano");
        onboarding.setInstitution(institution);

        AOOResource aooResource = new AOOResource();
        when(aooApi.findByUnicodeUsingGET(institution.getSubunitCode(), null))
                .thenReturn(aooResource);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromIpaUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);

        ArgumentCaptor<InstitutionFromIpaPost> captor = ArgumentCaptor.forClass(InstitutionFromIpaPost.class);
        ArgumentCaptor<String> subunitCodeCaptor = ArgumentCaptor.forClass(String.class);
        verify(aooApi, times(1))
                .findByUnicodeUsingGET(subunitCodeCaptor.capture(), any());
        assertEquals(institution.getSubunitCode(), subunitCodeCaptor.getValue());
        verify(institutionApi, times(1))
                .createInstitutionFromIpaUsingPOST(captor.capture());
        assertEquals(institution.getTaxCode(), captor.getValue().getTaxCode());
        assertEquals(institution.getSubunitCode(), captor.getValue().getSubunitCode());
        assertEquals(institution.getRea(), captor.getValue().getRea());
        assertEquals(institution.getShareCapital(), captor.getValue().getShareCapital());
        assertEquals(institution.getBusinessRegisterPlace(), captor.getValue().getBusinessRegisterPlace());
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreatePaUO() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setTaxCode("taxCode");
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        institution.setSubunitType(InstitutionPaSubunitType.UO);
        institution.setSubunitCode("code");
        institution.setRea("REA123");
        institution.setShareCapital("10000");
        institution.setBusinessRegisterPlace("Milano");
        onboarding.setInstitution(institution);

        UOResource uoResource = new UOResource();
        when(uoApi.findByUnicodeUsingGET1(institution.getSubunitCode(), institution.getInstitutionType().name()))
                .thenReturn(uoResource);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                onboarding.getInstitution().getSubunitCode(), null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromIpaUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);

        ArgumentCaptor<InstitutionFromIpaPost> captor = ArgumentCaptor.forClass(InstitutionFromIpaPost.class);
        ArgumentCaptor<String> subunitCodeCaptor = ArgumentCaptor.forClass(String.class);
        verify(uoApi, times(1))
                .findByUnicodeUsingGET1(subunitCodeCaptor.capture(), any());
        assertEquals(institution.getSubunitCode(), subunitCodeCaptor.getValue());
        verify(institutionApi, times(1))
                .createInstitutionFromIpaUsingPOST(captor.capture());
        assertEquals(institution.getTaxCode(), captor.getValue().getTaxCode());
        assertEquals(institution.getSubunitCode(), captor.getValue().getSubunitCode());
        assertEquals(institution.getRea(), captor.getValue().getRea());
        assertEquals(institution.getShareCapital(), captor.getValue().getShareCapital());
        assertEquals(institution.getBusinessRegisterPlace(), captor.getValue().getBusinessRegisterPlace());
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundInstitutionAndCreatePa() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        institution.setTaxCode("taxCode");
        institution.setRea("REA123");
        institution.setShareCapital("10000");
        institution.setBusinessRegisterPlace("Milano");
        onboarding.setInstitution(institution);

        InstitutionResource institutionResource = new InstitutionResource();
        when(institutionRegistryProxyApi.findInstitutionUsingGET(institution.getTaxCode(), null, null))
                .thenReturn(institutionResource);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                null, null, null, null, null))
                .thenReturn(response);

        InstitutionResponse institutionResponse = dummyInstitutionResponse();
        when(institutionApi.createInstitutionFromIpaUsingPOST(any())).thenReturn(institutionResponse);

        mockOnboardingUpdateAndExecuteCreateInstitution(onboarding);

        ArgumentCaptor<InstitutionFromIpaPost> captor = ArgumentCaptor.forClass(InstitutionFromIpaPost.class);
        ArgumentCaptor<String> taxCodeCaptor = ArgumentCaptor.forClass(String.class);
        verify(institutionRegistryProxyApi, times(1))
                .findInstitutionUsingGET(taxCodeCaptor.capture(), any(), any());
        assertEquals(institution.getTaxCode(), taxCodeCaptor.getValue());
        verify(institutionApi, times(1))
                .createInstitutionFromIpaUsingPOST(captor.capture());
        assertEquals(institution.getTaxCode(), captor.getValue().getTaxCode());
        assertEquals(institution.getRea(), captor.getValue().getRea());
        assertEquals(institution.getShareCapital(), captor.getValue().getShareCapital());
        assertEquals(institution.getBusinessRegisterPlace(), captor.getValue().getBusinessRegisterPlace());
    }

    @Test
    void createInstitutionAndPersistInstitutionId_notFoundOnIpaThrowsResourceNotFoundException() {
        Onboarding onboarding = createOnboarding();

        Institution institution = new Institution();
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.GSP);
        onboarding.setInstitution(institution);

        WebApplicationException e = new WebApplicationException(404);
        when(institutionRegistryProxyApi.findInstitutionUsingGET(institution.getTaxCode(), null, null))
                .thenThrow(e);

        InstitutionsResponse response = new InstitutionsResponse();
        when(institutionApi.getInstitutionsUsingGET(onboarding.getInstitution().getTaxCode(),
                null, Origin.IPA.name(), null, null, null))
                .thenReturn(response);

        assertThrows(ResourceNotFoundException.class,
                () -> inTenant("AR", () -> completionServiceDefault.createInstitutionAndPersistInstitutionId(onboarding)));

        verify(institutionApi, never()).createInstitutionUsingPOST(any());
        verify(institutionApi, never()).createInstitutionFromIpaUsingPOST(any());
    }


    void mockOnboardingUpdateWhenPersistOnboarding(Onboarding onboarding) {
        PanacheUpdate panacheUpdateMock = mock(PanacheUpdate.class);
        when(panacheUpdateMock.where("_id", onboarding.getId()))
                .thenReturn(Long.valueOf(1));
        when(onboardingRepository.update("activatedAt = ?1 and updatedAt = ?2 ", any(), any()))
                .thenReturn(panacheUpdateMock);
    }

    @Test
    void persistOnboarding_emailIsEmpty() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setOrigin(Origin.SELC);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setInstitutionType(InstitutionType.PRV);

        when(institutionApi.onboardingInstitutionUsingPOST(any(), any()))
                .thenReturn(new InstitutionResponse());
        DocumentResponse document = new DocumentResponse();
        document.setContractSigned("contract-signed-path");
        when(documentService.getDocumentByOnboardingIdOrNull(onboarding.getId()))
                .thenReturn(document);

        mockOnboardingUpdateWhenPersistOnboarding(onboarding);

        completionServiceDefault.persistOnboarding(onboarding);

        ArgumentCaptor<InstitutionOnboardingRequest> captor = ArgumentCaptor.forClass(InstitutionOnboardingRequest.class);
        verify(institutionApi, times(1))
                .onboardingInstitutionUsingPOST(any(), captor.capture());

        verify(documentService, times(1))
                .getDocumentByOnboardingIdOrNull(onboarding.getId());

        InstitutionOnboardingRequest actual = captor.getValue();
        assertEquals(productId, actual.getProductId());
    }

    @Test
    void persistOnboarding_documentNotFound_shouldSkipContractPath() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setOrigin(Origin.SELC);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setInstitutionType(InstitutionType.PRV);

        when(documentService.getDocumentByOnboardingIdOrNull(onboarding.getId()))
                .thenReturn(null);
        when(institutionApi.onboardingInstitutionUsingPOST(any(), any()))
                .thenReturn(new InstitutionResponse());

        mockOnboardingUpdateWhenPersistOnboarding(onboarding);

        completionServiceDefault.persistOnboarding(onboarding);

        ArgumentCaptor<InstitutionOnboardingRequest> captor = ArgumentCaptor.forClass(InstitutionOnboardingRequest.class);
        verify(institutionApi, times(1))
                .onboardingInstitutionUsingPOST(any(), captor.capture());

        InstitutionOnboardingRequest actual = captor.getValue();
        assertNull(actual.getContractPath());
    }

    @Test
    void persistOnboarding() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setOrigin(Origin.SELC);
        onboarding.getInstitution().setOriginId("originId");
        onboarding.getInstitution().setInstitutionType(InstitutionType.PRV);
        onboarding.setActivatedAt(LocalDateTime.now());
        when(institutionApi.onboardingInstitutionUsingPOST(any(), any()))
                .thenReturn(new InstitutionResponse());
        DocumentResponse document = new DocumentResponse();
        document.setContractSigned("contract-signed-path");
        when(documentService.getDocumentByOnboardingIdOrNull(onboarding.getId()))
                .thenReturn(document);

        mockOnboardingUpdateWhenPersistOnboarding(onboarding);

        completionServiceDefault.persistOnboarding(onboarding);

        ArgumentCaptor<InstitutionOnboardingRequest> captor = ArgumentCaptor.forClass(InstitutionOnboardingRequest.class);
        verify(institutionApi, times(1))
                .onboardingInstitutionUsingPOST(any(), captor.capture());

        verify(documentService, times(1))
                .getDocumentByOnboardingIdOrNull(onboarding.getId());

        InstitutionOnboardingRequest actual = captor.getValue();
        assertEquals(onboarding.getProductId(), actual.getProductId());
        assertEquals(onboarding.getPricingPlan(), actual.getPricingPlan());
        assertEquals(document.getContractSigned(), actual.getContractPath());
        assertEquals(onboarding.getIsAggregator(), actual.getIsAggregator());
        assertEquals(actual.getActivatedAt().getDayOfYear(), onboarding.getActivatedAt().getDayOfYear());
    }

    @Test
    void persistOnboarding_flagDisabledPreservesPersistenceForConflictingCompletedOnboarding() {
        // TEMPORARY SELC-9929: verifies the default-disabled flag preserves existing persistence behavior.
        Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
        when(institutionApi.onboardingInstitutionUsingPOST(any(), any()))
                .thenReturn(new InstitutionResponse());
        when(documentService.getDocumentByOnboardingIdOrNull(onboarding.getId())).thenReturn(null);

        completionServiceDefault.persistOnboarding(onboarding);

        verify(onboardingRepository, never()).findByFilters(any(), any(), any(), any(), any());
        verify(institutionApi).onboardingInstitutionUsingPOST(any(), any());
    }

    @Test
    void persistUsers_flagDisabledPreservesUserCreationForConflictingCompletedOnboarding() {
        // TEMPORARY SELC-9932: verifies the default-disabled flag preserves existing user creation behavior.
        Onboarding onboarding = createRtpOnboarding("current", InstitutionType.TSP);
        createDummyUser(onboarding);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(new ServerResponse(null, 200, null));
        when(productService.getProduct(any())).thenReturn(createProductWithRoleMapping(false));

        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        verify(onboardingRepository, never()).findByFilters(any(), any(), any(), any(), any());
        verify(userControllerApi).createUserByUserId(any(), any());
    }

    @Test
    void sendCompletedEmail() {

        ProductResponse product = createDummyProduct();
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setDigitalAddress("test@pec.it");
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, "INSTITUTION");
        User user = createDummyUser(onboarding);

        ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        when(productService.getValidProduct(onboarding.getProductId()))
                .thenReturn(product);
        when(userRegistryApi.findByIdUsingGET(USERS_FIELD_LIST, user.getId()))
                .thenReturn(userResource);
        doNothing().when(notificationService).sendCompletedEmail(any(), any(), any());

        completionServiceDefault.sendCompletedEmail(onboardingWorkflow);

        Mockito.verify(notificationService, times(1))
                .sendCompletedEmail(any(), any(), any());
    }

    @Test
    void sendCompletedEmail_contractUpdate_shouldSendOnlyToPec() {
        ProductResponse product = createDummyProduct();
        Onboarding onboarding = createOnboarding();
        onboarding.setWorkflowType(WorkflowType.CONTRACT_UPDATE);
        onboarding.getInstitution().setDigitalAddress("test@pec.it");
        createDummyUser(onboarding);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, "INSTITUTION");
        when(productService.getValidProduct(onboarding.getProductId())).thenReturn(product);

        completionServiceDefault.sendCompletedEmail(onboardingWorkflow);

        verify(notificationService).sendCompletedEmail(List.of("test@pec.it"), product, onboardingWorkflow);
        verifyNoInteractions(userRegistryApi);
    }

    @Test
    void sendCompletedEmail_shouldSkipWhenDigitalAddressIsNull() {

        Onboarding onboarding = createOnboarding();
        // digitalAddress is null by default
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, "INSTITUTION");

        completionServiceDefault.sendCompletedEmail(onboardingWorkflow);

        Mockito.verify(notificationService, times(0))
                .sendCompletedEmail(any(), any(), any());
        Mockito.verify(productService, times(0))
                .getValidProduct(any());
    }

    @Test
    void sendCompletedEmail_shouldSkipWhenDigitalAddressIsBlank() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setDigitalAddress("");
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, "INSTITUTION");

        completionServiceDefault.sendCompletedEmail(onboardingWorkflow);

        verify(notificationService, never()).sendCompletedEmail(any(), any(), any());
        verify(productService, never()).getValidProduct(any());
    }

    @Test
    void sendDeletedEmail_shouldSkipWhenDigitalAddressIsBlank() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setDigitalAddress("");
        when(onboardingRepository.findByIdOptional("onboardingId")).thenReturn(Optional.of(onboarding));

        completionServiceDefault.sendDeletedEmail("onboardingId");

        verify(notificationService, never()).sendDeletedEmail(any(), any(), any());
        verify(productService, never()).getValidProduct(any());
    }

    @Test
    void sendDeletedEmail_shouldReadTemplateUnderTheTenantOfTheOnboarding() {
        Onboarding onboarding = createOnboarding();
        onboarding.setProductId(PROD_CED.getValue());
        onboarding.setTenantId("AR");
        onboarding.getInstitution().setDigitalAddress("test@pec.it");
        when(onboardingRepository.findByIdOptional("onboardingId")).thenReturn(Optional.of(onboarding));
        List<String> tenantsSeenByProduct = new ArrayList<>();
        when(productService.getValidProduct(PROD_CED.getValue())).thenAnswer(invocation -> {
            tenantsSeenByProduct.add(TenantContext.currentTenant());
            return createDummyProduct();
        });
        List<String> tenantsSeenByNotification = new ArrayList<>();
        doAnswer(invocation -> {
            tenantsSeenByNotification.add(TenantContext.currentTenant());
            return null;
        }).when(notificationService).sendDeletedEmail(any(), any(), any());

        completionServiceDefault.sendDeletedEmail("onboardingId");

        assertEquals(List.of("AR"), tenantsSeenByProduct);
        assertEquals(List.of("AR"), tenantsSeenByNotification);
        assertNull(TenantContext.currentTenant());
    }

    @Test
    void sendDeletedEmail_shouldFailWithoutTenantOnTheOnboarding() {
        Onboarding onboarding = createOnboarding();
        onboarding.setProductId(PROD_CED.getValue());
        onboarding.getInstitution().setDigitalAddress("test@pec.it");
        when(onboardingRepository.findByIdOptional("onboardingId")).thenReturn(Optional.of(onboarding));
        when(productService.getValidProduct(PROD_CED.getValue())).thenReturn(createDummyProduct());

        assertThrows(IllegalArgumentException.class, () -> completionServiceDefault.sendDeletedEmail("onboardingId"));

        Mockito.verify(productService, times(0)).getValidProduct(any());
        Mockito.verify(notificationService, times(0)).sendDeletedEmail(any(), any(), any());
    }

    @Test
    void sendMailRejection() {

        ProductResponse product = createDummyProduct();
        Onboarding onboarding = createOnboarding();
        createDummyUser(onboarding);

        ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        when(productService.getProduct(onboarding.getProductId()))
                .thenReturn(product);
        doNothing().when(notificationService).sendMailRejection(any(), any(), any());
        completionServiceDefault.sendMailRejection(onboarding);

        Mockito.verify(notificationService, times(1))
                .sendMailRejection(any(), any(), any());
    }

    @Test
    void sendCompletedEmailAggregate() {

        Onboarding onboarding = createOnboarding();
        Aggregator aggregator = new Aggregator();
        aggregator.setDescription("description");
        onboarding.setAggregator(aggregator);

        User user = createDummyUser(onboarding);

        ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        when(userRegistryApi.findByIdUsingGET(USERS_FIELD_LIST, user.getId()))
                .thenReturn(userResource);
        doNothing().when(notificationService).sendCompletedEmailAggregate(any(), any());

        completionServiceDefault.sendCompletedEmailAggregate(onboarding);

        Mockito.verify(notificationService, times(1))
                .sendCompletedEmailAggregate(any(), any());
    }

    @Test
    void persistUsers() {
        ProductResponse product = createProductWithRoleMapping(false);
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);
        onboarding.setDelegationId("delegationId");

        Response response = new ServerResponse(null, 200, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        Mockito.verify(userControllerApi, times(1))
                .createUserByUserId(any(), any());
    }

    @Test
    void persistUsers_skip() {
        ProductResponse product = createProductWithRoleMapping(true);
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);
        onboarding.setDelegationId("delegationId");

        when(productService.getProduct(any())).thenReturn(product);
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        Mockito.verifyNoInteractions(userControllerApi);
    }

    @Test
    void persistUsersWithException() {
        Onboarding onboarding = createOnboarding();
        createDummyUser(onboarding);
        ProductResponse product = createProductWithRoleMapping(true);

        Response response = new ServerResponse(null, 500, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);

        assertThrows(RuntimeException.class, () -> completionServiceDefault.persistUsers(onboarding));

    }

    @Test
    void persistUsers_withAggregatorAndNotProdPNAndWorkflowTypeIsImport() {
        // Given
        ProductResponse product = createProductWithRoleMapping(false);

        Onboarding onboarding = createOnboarding();
        onboarding.setProductId("product-not-pn");
        onboarding.setIsAggregator(true);
        onboarding.setWorkflowType(WorkflowType.IMPORT_AGGREGATION);
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);

        Response response = new ServerResponse(null, 200, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);

        ArgumentCaptor<org.openapi.quarkus.user_json.model.AddUserRoleDto> captor =
                ArgumentCaptor.forClass(org.openapi.quarkus.user_json.model.AddUserRoleDto.class);

        // When
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        // Then
        verify(userControllerApi, times(1)).createUserByUserId(anyString(), captor.capture());
        org.openapi.quarkus.user_json.model.AddUserRoleDto capturedDto = captor.getValue();
        assertEquals(true, capturedDto.getProduct().getToAddOnAggregates(),
                "toAddOnAggregates should be true when isAggregator=true and productId is not PROD_PN");
    }

    @Test
    void persistUsers_withAggregatorAndNotProdPNAndWorkflowTypeIsNotImport() {
        // Given
        ProductResponse product = createProductWithRoleMapping(false);

        Onboarding onboarding = createOnboarding();
        onboarding.setProductId("product-not-pn");
        onboarding.setIsAggregator(true);
        onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);

        Response response = new ServerResponse(null, 200, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);

        ArgumentCaptor<org.openapi.quarkus.user_json.model.AddUserRoleDto> captor =
                ArgumentCaptor.forClass(org.openapi.quarkus.user_json.model.AddUserRoleDto.class);

        // When
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        // Then
        verify(userControllerApi, times(1)).createUserByUserId(anyString(), captor.capture());
        org.openapi.quarkus.user_json.model.AddUserRoleDto capturedDto = captor.getValue();
        assertEquals(false, capturedDto.getProduct().getToAddOnAggregates());
    }

    @Test
    void persistUsers_withAggregatorAndProdPN() {
        // Given
        ProductResponse product = createProductWithRoleMapping(false);

        Onboarding onboarding = createOnboarding();
        onboarding.setProductId("prod-pn");
        onboarding.setIsAggregator(true);
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);

        Response response = new ServerResponse(null, 200, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);

        ArgumentCaptor<org.openapi.quarkus.user_json.model.AddUserRoleDto> captor =
                ArgumentCaptor.forClass(org.openapi.quarkus.user_json.model.AddUserRoleDto.class);

        // When
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        // Then
        verify(userControllerApi, times(1)).createUserByUserId(anyString(), captor.capture());
        org.openapi.quarkus.user_json.model.AddUserRoleDto capturedDto = captor.getValue();
        assertEquals(false, capturedDto.getProduct().getToAddOnAggregates(),
                "toAddOnAggregates should be false when productId is PROD_PN even if isAggregator=true");
    }

    @Test
    void persistUsers_withoutAggregator() {
        // Given
        ProductResponse product = createProductWithRoleMapping(false);

        Onboarding onboarding = createOnboarding();
        onboarding.setProductId("any-product");
        onboarding.setIsAggregator(false);
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        createDummyUser(onboarding);

        Response response = new ServerResponse(null, 200, null);
        when(userControllerApi.createUserByUserId(any(), any())).thenReturn(response);
        when(productService.getProduct(any())).thenReturn(product);

        ArgumentCaptor<org.openapi.quarkus.user_json.model.AddUserRoleDto> captor =
                ArgumentCaptor.forClass(org.openapi.quarkus.user_json.model.AddUserRoleDto.class);

        // When
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            completionServiceDefault.persistUsers(onboarding);
        }

        // Then
        verify(userControllerApi, times(1)).createUserByUserId(anyString(), captor.capture());
        org.openapi.quarkus.user_json.model.AddUserRoleDto capturedDto = captor.getValue();
        assertEquals(false, capturedDto.getProduct().getToAddOnAggregates(),
                "toAddOnAggregates should be false when isAggregator=false");
    }

    @Test
    void createDelegation() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setId("institution-id");
        onboarding.getInstitution().setDescription("institution-description");
        onboarding.getInstitution().setParentDescription("parent-description");
        Aggregator aggregator = new Aggregator();
        aggregator.setDescription("aggregator-description");
        aggregator.setId("aggregator-id");
        onboarding.setAggregator(aggregator);

        DelegationResponse delegationResponse = new DelegationResponse();
        delegationResponse.setId("delegation-id");

        ArgumentCaptor<DelegationRequest> capture = ArgumentCaptor.forClass(DelegationRequest.class);
        when(delegationApi.createDelegationUsingPOST(capture.capture()))
                .thenReturn(delegationResponse);

        String delegationId = completionServiceDefault.createDelegation(onboarding);

        Assertions.assertEquals(onboarding.getInstitution().getId(), capture.getValue().getFrom());
        Assertions.assertEquals(onboarding.getInstitution().getDescription(), capture.getValue().getInstitutionFromName());
        Assertions.assertEquals(onboarding.getAggregator().getId(), capture.getValue().getTo());
        Assertions.assertEquals(onboarding.getAggregator().getDescription(), capture.getValue().getInstitutionToName());
        Assertions.assertEquals(onboarding.getProductId(), capture.getValue().getProductId());
        Assertions.assertEquals(onboarding.getInstitution().getParentDescription(), capture.getValue().getInstitutionFromRootName());
        Assertions.assertEquals("EA", capture.getValue().getType().name());
        Assertions.assertEquals("delegation-id", delegationId);
        Mockito.verify(delegationApi, times(1))
                .createDelegationUsingPOST(capture.capture());
    }

    @Test
    void createDelegation_returnsTheDelegationCreatedByAPreviousAttempt() {
        Onboarding onboarding = onboardingToDelegate();
        when(delegationApi.createDelegationUsingPOST(any())).thenThrow(new WebApplicationException(409));
        DelegationWithPaginationResponse delegations = new DelegationWithPaginationResponse();
        delegations.setDelegations(List.of(
                delegation("deleted", "aggregator-id", DelegationResponse.StatusEnum.DELETED),
                delegation("other-aggregator", "another-id", DelegationResponse.StatusEnum.ACTIVE),
                delegation("expected", "aggregator-id", DelegationResponse.StatusEnum.ACTIVE)));
        when(delegationApi.getDelegationsUsingGET1("institution-id", "aggregator-id", productId, null, null, null, null, null))
                .thenReturn(delegations);

        assertEquals("expected", completionServiceDefault.createDelegation(onboarding));
    }

    @Test
    void createDelegation_failsWhenTheConflictIsWithAnotherDelegation() {
        Onboarding onboarding = onboardingToDelegate();
        WebApplicationException conflict = new WebApplicationException(409);
        when(delegationApi.createDelegationUsingPOST(any())).thenThrow(conflict);
        DelegationWithPaginationResponse delegations = new DelegationWithPaginationResponse();
        delegations.setDelegations(List.of(delegation("other", "another-id", DelegationResponse.StatusEnum.ACTIVE)));
        when(delegationApi.getDelegationsUsingGET1(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(delegations);

        assertSame(conflict, assertThrows(WebApplicationException.class,
                () -> completionServiceDefault.createDelegation(onboarding)));
    }

    @Test
    void createDelegation_doesNotLookUpDelegationsForOtherErrors() {
        Onboarding onboarding = onboardingToDelegate();
        when(delegationApi.createDelegationUsingPOST(any())).thenThrow(new WebApplicationException(500));

        assertThrows(WebApplicationException.class, () -> completionServiceDefault.createDelegation(onboarding));

        verify(delegationApi, never()).getDelegationsUsingGET1(any(), any(), any(), any(), any(), any(), any(), any());
    }

    private Onboarding onboardingToDelegate() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setId("institution-id");
        Aggregator aggregator = new Aggregator();
        aggregator.setId("aggregator-id");
        onboarding.setAggregator(aggregator);
        return onboarding;
    }

    private DelegationResponse delegation(
            String id, String brokerId, DelegationResponse.StatusEnum status) {
        DelegationResponse delegation = new DelegationResponse();
        delegation.setId(id);
        delegation.setInstitutionId("institution-id");
        delegation.setBrokerId(brokerId);
        delegation.setProductId(productId);
        delegation.setType(DelegationResponse.TypeEnum.EA);
        delegation.setStatus(status);
        return delegation;
    }

    @Test
    void createDelegationWithNullAggregator() {
        Onboarding onboarding = createOnboarding();
        onboarding.getInstitution().setId("institution-id");
        onboarding.getInstitution().setDescription("institution-description");

        Assertions.assertThrows(GenericOnboardingException.class,
                () -> completionServiceDefault.createDelegation(onboarding),
                "Aggregator is null, impossible to create delegation");
        Mockito.verifyNoInteractions(delegationApi);
    }

    @Test
    void resolveAggregatorInstitutionIdAlreadyPresent() throws Exception {
        Onboarding onboarding = createSampleOnboarding();
        onboarding.getInstitution().setId("aggregator-id");
        ObjectMapper mapper = configuredObjectMapper;
        String original = mapper.writeValueAsString(onboarding);

        String result = completionServiceDefault.resolveAggregatorInstitutionId(onboarding);

        assertEquals(mapper.readTree(original), mapper.readTree(result));
        verifyNoInteractions(onboardingRepository);
    }

    @Test
    void resolveAggregatorInstitutionIdFound() throws Exception {
        Onboarding onboarding = createSampleOnboarding();
        onboarding.getInstitution().setOriginId("origin-id");
        Onboarding found = createSampleOnboarding();
        found.getInstitution().setId("aggregator-id");
        when(onboardingRepository.findByFilters("taxCodeAggregate", null, "IPA", "origin-id", productId))
                .thenReturn(List.of(found));
        PanacheUpdate update = mock(PanacheUpdate.class);
        when(onboardingRepository.update("institution.id = ?1", "aggregator-id")).thenReturn(update);

        String result = completionServiceDefault.resolveAggregatorInstitutionId(onboarding);

        Onboarding resolved = configuredObjectMapper.readValue(result, Onboarding.class);
        assertEquals("aggregator-id", resolved.getInstitution().getId());
        assertEquals("aggregator-id", onboarding.getInstitution().getId());
        verify(onboardingRepository).findByFilters("taxCodeAggregate", null, "IPA", "origin-id", productId);
        verify(onboardingRepository).update("institution.id = ?1", "aggregator-id");
        verify(update).where("_id", onboarding.getId());
        verifyNoMoreInteractions(onboardingRepository);
    }

    @Test
    void resolveAggregatorInstitutionIdNotFound() throws Exception {
        Onboarding onboarding = createSampleOnboarding();
        onboarding.getInstitution().setOriginId("origin-id");
        ObjectMapper mapper = configuredObjectMapper;
        String original = mapper.writeValueAsString(onboarding);
        when(onboardingRepository.findByFilters("taxCodeAggregate", null, "IPA", "origin-id", productId))
                .thenReturn(List.of());

        String result = assertDoesNotThrow(() -> completionServiceDefault.resolveAggregatorInstitutionId(onboarding));

        assertNull(mapper.readValue(result, Onboarding.class).getInstitution().getId());
        assertEquals(mapper.readTree(original), mapper.readTree(result));
        verify(onboardingRepository).findByFilters("taxCodeAggregate", null, "IPA", "origin-id", productId);
        verifyNoMoreInteractions(onboardingRepository);
    }

    @Test
    void testCreateAggregateOnboardingRequest() {
        // Given
        OnboardingAggregateOrchestratorInput input = createSampleOnboardingInput();
        Onboarding onboardingToUpdate = createSampleOnboarding();

        // When
        String onboardingId = completionServiceDefault.createAggregateOnboardingRequest(input);

        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());

        assertNotEquals(onboardingToUpdate.getId(), onboardingId);
        assertEquals(input.getAggregate().getTaxCode(), onboardingToUpdate.getInstitution().getTaxCode());
        verify(onboardingRepository, never()).findByFilters(any(), any(), any(), any(), any());
        verify(onboardingRepository, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void testCreateAggregateOnboardingRequestWithoutInstitutionId() {
        // Given
        OnboardingAggregateOrchestratorInput input = createSampleOnboardingInput();
        input.getInstitution().setId(null);
        Onboarding onboardingToUpdate = createSampleOnboarding();
        Institution aggregator = new Institution();
        aggregator.setId("aggregator-id");
        Onboarding onboardingAggregator = new Onboarding();
        onboardingAggregator.setInstitution(aggregator);
        List<Onboarding> onboardingList = new ArrayList<>();
        onboardingList.add(onboardingAggregator);

        // When
        when(onboardingRepository.findByFilters(any(), eq(null), any(), any(), any())).thenReturn(onboardingList);
        PanacheUpdate update = mock(PanacheUpdate.class);
        when(onboardingRepository.update("institution.id = ?1", "aggregator-id")).thenReturn(update);
        String onboardingId = completionServiceDefault.createAggregateOnboardingRequest(input);

        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());

        assertNotEquals(onboardingToUpdate.getId(), onboardingId);
        assertEquals(input.getAggregate().getTaxCode(), onboardingToUpdate.getInstitution().getTaxCode());
        assertEquals("aggregator-id", input.getInstitution().getId());
        verify(onboardingRepository).update("institution.id = ?1", "aggregator-id");
        verify(update).where("_id", input.getId());
        verify(onboardingRepository, never()).findById(any());
        ArgumentCaptor<Onboarding> persisted = ArgumentCaptor.forClass(Onboarding.class);
        verify(onboardingRepository).persist(persisted.capture());
        assertEquals(onboardingId, persisted.getValue().getId());
        assertEquals(WorkflowIds.childOnboardingId(
                input.getId(), input.getAggregate().getTaxCode(), input.getAggregate().getSubunitCode()), onboardingId);
        assertNotEquals(input.getId(), persisted.getValue().getId());
        assertEquals("aggregator-id", persisted.getValue().getAggregator().getId());
    }

    @Test
    void createAggregateOnboardingRequest_restartsTheFailedChildOfAPreviousAttempt() {
        OnboardingAggregateOrchestratorInput input = createSampleOnboardingInput();
        doThrow(new com.mongodb.MongoWriteException(
                new com.mongodb.WriteError(11000, "duplicate key", new org.bson.BsonDocument()),
                new com.mongodb.ServerAddress()))
                .when(onboardingRepository).persist(any(Onboarding.class));
        com.mongodb.client.MongoCollection<Onboarding> collection = mock(com.mongodb.client.MongoCollection.class);
        when(onboardingRepository.mongoCollection()).thenReturn(collection);
        when(collection.updateOne(any(org.bson.conversions.Bson.class), any(org.bson.conversions.Bson.class)))
                .thenReturn(com.mongodb.client.result.UpdateResult.acknowledged(1, 1L, null));

        String childId;
        try (TenantContext.Scope ignored = TenantContext.open("AR")) {
            childId = completionServiceDefault.createAggregateOnboardingRequest(input);
        }

        ArgumentCaptor<org.bson.conversions.Bson> filter = ArgumentCaptor.forClass(org.bson.conversions.Bson.class);
        ArgumentCaptor<org.bson.conversions.Bson> update = ArgumentCaptor.forClass(org.bson.conversions.Bson.class);
        verify(collection).updateOne(filter.capture(), update.capture());
        org.bson.Document condition = (org.bson.Document) filter.getValue();
        assertEquals(childId, condition.getString("_id"));
        assertEquals(new org.bson.Document("$in", List.of("FAILED", "PENDING")), condition.get("status"));
        assertEquals("PENDING",
                ((org.bson.Document) update.getValue()).get("$set", org.bson.Document.class).getString("status"));
    }

    public static OnboardingAggregateOrchestratorInput createSampleOnboardingInput() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();

        input.setId("1");
        input.setProductId("productId");
        input.setTestEnvProductIds(Collections.singletonList("testEnvProductId"));
        input.setPricingPlan("pricingPlan");

        Billing billing = new Billing();
        input.setBilling(billing);

        input.setSignContract(true);
        input.setExpiringDate(LocalDateTime.MAX);
        input.setUserRequestUid("example-uid");
        input.setWorkflowInstanceId("workflowInstanceId");
        input.setCreatedAt(LocalDateTime.MAX);
        input.setUpdatedAt(LocalDateTime.MAX);
        input.setActivatedAt(LocalDateTime.MAX);
        input.setDeletedAt(null);
        input.setReasonForReject(null);

        Institution institution = new Institution();
        institution.setOrigin(Origin.IPA);
        institution.setInstitutionType(InstitutionType.PA);
        institution.setId("institutionId");
        institution.setDescription("description");
        institution.setTaxCode("taxCode");
        input.setInstitution(institution);

        Institution aggregate = new Institution();
        aggregate.setTaxCode("taxCodeAggregate");
        aggregate.setDescription("descriptionAggregate");
        input.setAggregate(aggregate);

        User user = new User();
        input.setUsers(Collections.singletonList(user));

        return input;
    }

    // Method to create sample Onboarding
    public static Onboarding createSampleOnboarding() {
        Onboarding onboarding = new Onboarding();

        onboarding.setId("1");
        onboarding.setProductId("productId");
        onboarding.setTestEnvProductIds(Collections.singletonList("testEnvProductId"));
        onboarding.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATE);
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        institution.setOrigin(Origin.IPA);
        institution.setDescription("descriptionAggregate");
        institution.setTaxCode("taxCodeAggregate");
        onboarding.setInstitution(institution);
        onboarding.setUsers(Collections.singletonList(new User()));
        onboarding.setPricingPlan("pricingPlan");
        onboarding.setBilling(new Billing());
        onboarding.setSignContract(true);
        onboarding.setExpiringDate(LocalDateTime.MAX);
        onboarding.setStatus(OnboardingStatus.PENDING);
        onboarding.setUserRequester(UserRequester.builder().userRequestUid("example-uid").build());
        onboarding.setWorkflowInstanceId("workflowInstanceId");
        onboarding.setCreatedAt(LocalDateTime.MAX);
        onboarding.setUpdatedAt(LocalDateTime.MAX);
        onboarding.setActivatedAt(LocalDateTime.MAX);
        onboarding.setDeletedAt(null);
        onboarding.setReasonForReject(null);

        Aggregator aggregator = new Aggregator();
        aggregator.setId("institutionId");
        aggregator.setDescription("description");
        aggregator.setTaxCode("taxCode");
        onboarding.setAggregator(aggregator);

        return onboarding;
    }

    @Test
    void sendTestEmail() {
        ExecutionContext executionContext = mock(ExecutionContext.class);
        when(executionContext.getLogger()).thenReturn(Logger.getGlobal());

        doNothing().when(notificationService).sendTestEmail();

        completionServiceDefault.sendTestEmail();

        Mockito.verify(notificationService, times(1))
                .sendTestEmail();
    }

    @Test
    void checkExistsDelegationTrue() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();
        Institution aggregate = new Institution();
        aggregate.setTaxCode("taxCode");
        input.setAggregate(aggregate);

        Institution aggregator = new Institution();
        aggregator.setId("aggregatorId");
        input.setInstitution(aggregator);

        DelegationWithPaginationResponse delegationWithPaginationResponse = new DelegationWithPaginationResponse();
        DelegationResponse delegation = new DelegationResponse();
        delegation.setStatus(DelegationResponse.StatusEnum.ACTIVE);
        delegationWithPaginationResponse.setDelegations(List.of(delegation));

        when(delegationApi.getDelegationsUsingGET1(null, input.getInstitution().getId(), null, null, aggregate.getTaxCode(), null, null, null))
                .thenReturn(delegationWithPaginationResponse);

        String result = completionServiceDefault.existsDelegation(input);

        assertTrue(Boolean.parseBoolean(result));
    }

    @Test
    void checkExistsDelegationError() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();
        Institution aggregate = new Institution();
        aggregate.setTaxCode("taxCode");
        input.setAggregate(aggregate);

        Institution aggregator = new Institution();
        aggregator.setId("aggregatorId");
        input.setInstitution(aggregator);

        when(delegationApi.getDelegationsUsingGET1(null, input.getInstitution().getId(), null, null, aggregate.getTaxCode(), null, null, null))
                .thenThrow(WebApplicationException.class);

        Assertions.assertThrows(GenericOnboardingException.class, () -> completionServiceDefault.existsDelegation(input));
    }

    @Test
    void checkExistsDelegationFalse() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();
        Institution aggregate = new Institution();
        aggregate.setTaxCode("taxCode");
        input.setAggregate(aggregate);

        Institution aggregator = new Institution();
        aggregator.setId("aggregatorId");
        input.setInstitution(aggregator);

        DelegationWithPaginationResponse delegationWithPaginationResponse = new DelegationWithPaginationResponse();
        delegationWithPaginationResponse.setDelegations(Collections.emptyList());
        when(delegationApi.getDelegationsUsingGET1(null, aggregator.getId(), null, null, aggregator.getTaxCode(), null, null, null))
                .thenReturn(delegationWithPaginationResponse);

        String result = completionServiceDefault.existsDelegation(input);

        assertFalse(Boolean.parseBoolean(result));
    }

    @Test
    void checkExistsDelegationFalseWithNullInstitutionId() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();
        Institution aggregate = new Institution();
        Institution aggregator = new Institution();
        aggregate.setTaxCode("taxCode");
        input.setAggregate(aggregate);
        input.setInstitution(aggregator);
        Onboarding onboardingAggregator = new Onboarding();
        Institution foundInstitution = new Institution();
        foundInstitution.setId("aggregator-id");

        input.getInstitution().setOrigin(Origin.IPA);
        input.getInstitution().setOriginId("originId");
        input.getInstitution().setTaxCode("taxCode");
        onboardingAggregator.setInstitution(foundInstitution);
        input.setId("onboarding-id");
        input.setProductId("prod-io");

        List<Onboarding> onboardingList = new ArrayList<>();
        onboardingList.add(onboardingAggregator);

        when(onboardingRepository.findByFilters(any(), eq(null), any(), any(), any())).thenReturn(onboardingList);
        PanacheUpdate update = mock(PanacheUpdate.class);
        when(onboardingRepository.update("institution.id = ?1", "aggregator-id")).thenReturn(update);

        DelegationWithPaginationResponse delegationWithPaginationResponse = new DelegationWithPaginationResponse();
        delegationWithPaginationResponse.setDelegations(Collections.emptyList());
        when(delegationApi.getDelegationsUsingGET1(null, "aggregator-id", null, null, aggregate.getTaxCode(), null, null, null))
                .thenReturn(delegationWithPaginationResponse);

        String result = completionServiceDefault.existsDelegation(input);

        assertFalse(Boolean.parseBoolean(result));
        assertEquals("aggregator-id", input.getInstitution().getId());
        verify(onboardingRepository).update("institution.id = ?1", "aggregator-id");
        verify(update).where("_id", input.getId());
        verify(onboardingRepository, never()).findById(any());
        verify(onboardingRepository, never()).persistOrUpdate(any(Onboarding.class));
        verify(delegationApi).getDelegationsUsingGET1(null, "aggregator-id", null, null, aggregate.getTaxCode(), null, null, null);
    }

    @Test
    void checkExistsDelegationFalseOnboardingNotFound() {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();
        Institution aggregate = new Institution();
        Institution aggregator = new Institution();
        aggregate.setTaxCode("taxCode");
        input.setAggregate(aggregate);
        input.setInstitution(aggregator);

        input.getInstitution().setOrigin(Origin.IPA);
        input.getInstitution().setOriginId("originId");
        input.getInstitution().setTaxCode("taxCode");
        input.setProductId("prod-io");

        when(onboardingRepository.findByFilters(any(), eq(null), any(), any(), any())).thenReturn(List.of());

        Assertions.assertThrows(GenericOnboardingException.class, () -> completionServiceDefault.existsDelegation(input));

    }

    @Test
    void institutionAndAggregateHaveIds() throws Exception {
        OnboardingAggregateOrchestratorInput input = buildInput("inst123", "agg123");
        Onboarding onboarding = new Onboarding();
        when(onboardingMapper.mapToOnboarding(input)).thenReturn(onboarding);
        when(objectMapper.writeValueAsString(onboarding)).thenReturn("json");

        String result = completionServiceDefault.verifyOnboardingAggregate(input);
        assertTrue(result.contains("\"id\""));
        assertTrue(result.contains("\"productId\":\"product1\""));
        assertTrue(result.contains("\"institution\":{\"id\":\"agg123\""));
        assertTrue(result.contains("\"aggregator\":{\"id\":\"inst123\""));
    }

    @Test
    void institutionIdNull_foundInDb() throws Exception {
        OnboardingAggregateOrchestratorInput input = buildInput(null, "agg123");
        Institution institutionFromDb = new Institution();
        institutionFromDb.setId("foundInstId");
        Onboarding onboardingDb = new Onboarding();
        onboardingDb.setInstitution(institutionFromDb);
        when(onboardingRepository.findByFilters(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(onboardingDb));

        Onboarding onboarding = new Onboarding();
        when(onboardingMapper.mapToOnboarding(input)).thenReturn(onboarding);
        when(objectMapper.writeValueAsString(onboarding)).thenReturn("json");

        String result = completionServiceDefault.verifyOnboardingAggregate(input);
        assertTrue(result.contains("\"id\""));
        assertTrue(result.contains("\"productId\":\"product1\""));
        assertTrue(result.contains("\"institution\":{\"id\":\"agg123\""));
        assertEquals("foundInstId", input.getInstitution().getId());
    }

    @Test
    void institutionIdNull_notFoundInDb() {
        OnboardingAggregateOrchestratorInput input = buildInput(null, "agg123");
        when(onboardingRepository.findByFilters(any(), any(), any(), any(), any()))
                .thenReturn(Collections.emptyList());

        GenericOnboardingException exception = assertThrows(GenericOnboardingException.class,
                () -> completionServiceDefault.verifyOnboardingAggregate(input));
        assertEquals("Onboarding not found", exception.getMessage());
    }

    @Test
    void aggregateIdNull_foundInDb() throws Exception {
        OnboardingAggregateOrchestratorInput input = buildInput("inst123", null);
        Institution aggregateFromDb = new Institution();
        aggregateFromDb.setId("aggFound");
        Onboarding onboardingDb = new Onboarding();
        onboardingDb.setInstitution(aggregateFromDb);
        when(onboardingRepository.findByFilters(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(onboardingDb));

        Onboarding onboarding = new Onboarding();
        when(onboardingMapper.mapToOnboarding(input)).thenReturn(onboarding);
        when(objectMapper.writeValueAsString(onboarding)).thenReturn("json");

        String result = completionServiceDefault.verifyOnboardingAggregate(input);
        assertTrue(result.contains("\"id\""));
        assertTrue(result.contains("\"productId\":\"product1\""));
        assertTrue(result.contains("\"aggregator\":{\"id\":\"inst123\""));
        assertEquals("aggFound", input.getAggregate().getId());
    }

    @Test
    void aggregateIdNull_notFoundInDb() throws Exception {
        OnboardingAggregateOrchestratorInput input = buildInput("inst123", null);
        when(onboardingRepository.findByFilters(any(), any(), any(), any(), any()))
                .thenReturn(Collections.emptyList());

        Onboarding onboarding = new Onboarding();
        when(onboardingMapper.mapToOnboarding(input)).thenReturn(onboarding);
        when(objectMapper.writeValueAsString(onboarding)).thenReturn("json");

        String result = completionServiceDefault.verifyOnboardingAggregate(input);
        assertTrue(result.contains("\"id\""));
        assertTrue(result.contains("\"productId\":\"product1\""));
        assertTrue(result.contains("\"aggregator\":{\"id\":\"inst123\""));
        assertNull(input.getAggregate().getId());
    }

    @Test
    void bothIdsNull_bothFoundInDb() throws Exception {
        OnboardingAggregateOrchestratorInput input = buildInput(null, null);
        Institution inst = new Institution();
        inst.setId("instId");
        Institution agg = new Institution();
        agg.setId("aggId");

        Onboarding onboardingInstitution = new Onboarding();
        onboardingInstitution.setInstitution(inst);
        Onboarding onboardingAggregate = new Onboarding();
        onboardingAggregate.setInstitution(agg);

        when(onboardingRepository.findByFilters(any(), any(), any(), any(), any()))
                .thenReturn(Collections.singletonList(onboardingInstitution))
                .thenReturn(Collections.singletonList(onboardingAggregate));

        Onboarding onboarding = new Onboarding();
        when(onboardingMapper.mapToOnboarding(input)).thenReturn(onboarding);
        when(objectMapper.writeValueAsString(onboarding)).thenReturn("json");

        String result = completionServiceDefault.verifyOnboardingAggregate(input);
        assertTrue(result.contains("\"id\""));
        assertTrue(result.contains("\"productId\":\"product1\""));
        assertEquals("instId", input.getInstitution().getId());
        assertEquals("aggId", input.getAggregate().getId());
    }

    @Test
    void forceInstitutionCreationForPnpg() {
        // given: PNPG forces the institution persist (onboarding-functions.behaviour.*.pnpg=true)
        Onboarding onboarding = createOnboarding();

        Institution institutionPg = new Institution();
        institutionPg.setTaxCode("taxCode");
        institutionPg.setInstitutionType(InstitutionType.PG);
        institutionPg.setOrigin(Origin.INFOCAMERE);
        onboarding.setInstitution(institutionPg);

        when(institutionApi.createInstitutionFromInfocamereUsingPOST(any()))
                .thenReturn(dummyInstitutionResponse());

        // when
        InstitutionResponse response =
                inTenant("PNPG", () -> completionServiceDefault.createOrRetrieveInstitution(onboarding));

        // then
        assertNotNull(response);
        verify(institutionApi, times(1)).createInstitutionFromInfocamereUsingPOST(any());
        verify(institutionApi, never()).getInstitutionsUsingGET(any(), any(), any(), any(), any(), any());
    }

    private static <T> T inTenant(String tenant, java.util.function.Supplier<T> call) {
        try (TenantContext.Scope ignored = TenantContext.open(tenant)) {
            return call.get();
        }
    }

    @Test
    void retrieveAggregates() {
        Onboarding onboarding = createOnboarding();
        DelegationWithPaginationResponse delegationWithPaginationResponse = new DelegationWithPaginationResponse();
        List<DelegationResponse> delegationResponses = new ArrayList<>();
        DelegationResponse delegationResponse = new DelegationResponse();
        delegationResponses.add(delegationResponse);
        delegationWithPaginationResponse.setDelegations(delegationResponses);
        when(delegationApi.getDelegationsUsingGET1(any(), eq(onboarding.getInstitution().getId()), eq(onboarding.getProductId()), any(), any(), any(), any(), any()))
                .thenReturn(delegationWithPaginationResponse);
        List<DelegationResponse> delegations = completionServiceDefault.retrieveAggregates(onboarding);

        assertEquals(delegationResponses, delegations);
        verify(delegationApi, times(1)).getDelegationsUsingGET1(any(), eq(onboarding.getInstitution().getId()), eq(onboarding.getProductId()), any(), any(), any(), any(), any());

    }

    private OnboardingAggregateOrchestratorInput buildInput(String institutionId, String aggregateId) {
        OnboardingAggregateOrchestratorInput input = new OnboardingAggregateOrchestratorInput();

        Institution inst = new Institution();
        inst.setId(institutionId);
        inst.setOriginId("originInst");
        inst.setTaxCode("taxInst");
        inst.setOrigin(Origin.IPA);

        Institution agg = new Institution();
        agg.setId(aggregateId);
        agg.setOriginId("originAgg");
        agg.setTaxCode("taxAgg");
        agg.setOrigin(Origin.IPA);

        input.setInstitution(inst);
        input.setAggregate(agg);
        input.setProductId("product1");
        return input;
    }

    private User createDummyUser(Onboarding onboarding) {
        User user = new User();
        user.setRole(PartyRole.MANAGER);
        user.setId("user-id");
        onboarding.setUsers(List.of(user));
        return user;
    }

    private InstitutionResponse dummyInstitutionResponse() {
        InstitutionResponse response = new InstitutionResponse();
        response.setId("response-id");
        return response;
    }

    private Onboarding createOnboarding() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(onboarding.getId());
        onboarding.setProductId(productId);
        onboarding.setPricingPlan("pricingPlan");
        onboarding.setUsers(List.of());
        onboarding.setInstitution(new Institution());
        onboarding.setUserRequester(UserRequester.builder().userRequestUid("example-uid").build());

        Billing billing = new Billing();
        billing.setPublicServices(true);
        billing.setRecipientCode("example");
        billing.setVatNumber("example");
        billing.setTaxCodeInvoicing("taxCodeInvoicing");
        onboarding.setBilling(billing);
        return onboarding;
    }

    private Onboarding createRtpOnboarding(String id, InstitutionType institutionType) {
        Onboarding onboarding = createOnboarding();
        onboarding.setId(id);
        onboarding.setProductId("prod-rtp");
        Institution institution = onboarding.getInstitution();
        institution.setTaxCode("tax-code");
        institution.setOrigin(Origin.SELC);
        institution.setOriginId("origin-id");
        institution.setId("institution-id");
        institution.setInstitutionType(institutionType);
        return onboarding;
    }

    private ProductResponse createDummyProduct() {
        ProductResponse product = createProductWithRoleMapping(false);
        product.setTitle("Title");
        product.setProductId(productId);
        return product;
    }

    private ProductResponse createProductWithRoleMapping(boolean skipUserCreation) {
        ProductResponse product = new ProductResponse();
        RoleMapping roleMapping = new RoleMapping();
        roleMapping.setRole(PartyRole.MANAGER.name());
        roleMapping.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.DEFAULT);
        roleMapping.setSkipUserCreation(skipUserCreation);
        product.setRoleMappings(List.of(roleMapping));
        ContractTemplateConfig institutionContract = contract(OnboardingType.INSTITUTION);
        ContractTemplateConfig userContract = contract(OnboardingType.USER);
        product.setContracts(List.of(institutionContract, userContract));
        return product;
    }

    private ContractTemplateConfig contract(OnboardingType onboardingType) {
        ContractTemplateConfig config = new ContractTemplateConfig();
        config.setOnboardingType(onboardingType);
        config.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.DEFAULT);
        config.setContractType(ContractType.CONTRACT);
        config.setEnabled(true);
        config.setPath("example");
        config.setVersion("version");
        return config;
    }

}
