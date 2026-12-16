package it.pagopa.selfcare.onboarding.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.UniAssertSubscriber;
import it.pagopa.selfcare.onboarding.common.DocumentType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.constants.CustomError;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.PayloadTooLargeException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.model.FormItem;
import it.pagopa.selfcare.onboarding.service.RegistryProxyService;
import it.pagopa.selfcare.onboarding.service.util.OnboardingUtils;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openapi.quarkus.document_json.api.DocumentContentControllerApi;
import org.openapi.quarkus.party_registry_proxy_json.model.UOResource;
import org.openapi.quarkus.product_json.model.ContractTemplateConfig;
import org.openapi.quarkus.product_json.model.ContractType;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

@QuarkusTest
class OnboardingUtilsTest {

    @Inject
    OnboardingUtils onboardingUtils;

    @InjectMock
    RegistryProxyService registryProxyService;

    @Test
    void getUoFromRecipientCode_shouldGetData() {
        final String recipientCode = "recipientCode";
        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIpa");

        when(registryProxyService.findUoByRecipientCode(anyString(), isNull()))
                .thenReturn(Uni.createFrom().item(uoResource));

        UniAssertSubscriber<UOResource> subscriber = onboardingUtils.getUoFromRecipientCode(recipientCode)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        subscriber.assertItem(uoResource);
    }

    @Test
    void getUoFromRecipientCode_shouldThrowResourceNotFound() {
        final String recipientCode = "recipientCode";

        when(registryProxyService.findUoByRecipientCode(anyString(), isNull()))
                .thenReturn(Uni.createFrom().failure(new WebApplicationException(Response.Status.NOT_FOUND)));

        UniAssertSubscriber<UOResource> subscriber = onboardingUtils.getUoFromRecipientCode(recipientCode)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        subscriber.assertFailedWith(ResourceNotFoundException.class);
    }

    @Test
    void getValidationRecipientCodeError_shouldReturnNull() {
        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIpa");
        uoResource.setCodiceFiscaleSfe("codiceFiscaleSfe");

        UniAssertSubscriber<CustomError> subscriber = onboardingUtils.getValidationRecipientCodeError("codiceIpa", uoResource)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        subscriber.assertCompleted().assertItem(null);
    }

    @Test
    void getValidationRecipientCodeError_shouldReturnNoAssociation() {
        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIpa");

        UniAssertSubscriber<CustomError> subscriber = onboardingUtils.getValidationRecipientCodeError("other", uoResource)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        subscriber.assertItem(CustomError.DENIED_NO_ASSOCIATION);
    }

    @Test
    void getValidationRecipientCodeError_shouldReturnNoBilling() {
        UOResource uoResource = new UOResource();
        uoResource.setCodiceIpa("codiceIpa");
        uoResource.setCodiceFiscaleSfe(null);

        UniAssertSubscriber<CustomError> subscriber = onboardingUtils.getValidationRecipientCodeError("codiceIpa", uoResource)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        subscriber.assertItem(CustomError.DENIED_NO_BILLING);
    }

    @Test
    void buildUploadSignedContractRequest_shouldBuildRequest() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId(UUID.randomUUID().toString());
        onboarding.setInstitution(new it.pagopa.selfcare.onboarding.entity.Institution());
        onboarding.getInstitution().setInstitutionType(it.pagopa.selfcare.onboarding.common.InstitutionType.PA);
        onboarding.setStatus(OnboardingStatus.PENDING_IN_REVIEW);

        ProductResponse product = new ProductResponse();
        product.setProductId("productId");
        product.setTitle("productTitle");
        ContractTemplateConfig contractTemplate = new ContractTemplateConfig();
        contractTemplate.setPath("path");
        contractTemplate.setVersion("version");
        contractTemplate.setContractType(ContractType.CONTRACT);
        contractTemplate.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.PA);
        product.setContracts(Collections.singletonList(contractTemplate));
        SigningConfiguration signingConfiguration = new SigningConfiguration();
        signingConfiguration.setSkipSignerIdentityCheck(true);
        product.setSigningConfiguration(signingConfiguration);


        File file = new File("file");
        FormItem formItem = FormItem.builder()
                .file(file)
                .fileName("fileName")
                .build();

        Uni<DocumentContentControllerApi.UploadSignedContractMultipartForm> result = onboardingUtils.buildUploadSignedContractRequest(
                onboarding, false, formItem, product, DocumentType.INSTITUTION, Collections.emptyList(), 1);

        UniAssertSubscriber<DocumentContentControllerApi.UploadSignedContractMultipartForm> subscriber = result.subscribe().withSubscriber(UniAssertSubscriber.create());
        DocumentContentControllerApi.UploadSignedContractMultipartForm form = subscriber.getItem();

        assertNotNull(form);
        assertFalse(form.skipSignatureVerification);
        assertEquals(formItem.getFile(), form._file);
        assertEquals(1, form.signingStep);
        assertNotNull(form.request);
        assertEquals(onboarding.getId(), form.request.getOnboardingId());
    }

    @Test
    void buildUploadSignedContractRequest_keepsMissingTemplateMetadataOptional() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId("onboarding-id");
        onboarding.setInstitution(new it.pagopa.selfcare.onboarding.entity.Institution());
        onboarding.getInstitution().setInstitutionType(it.pagopa.selfcare.onboarding.common.InstitutionType.PA);
        ProductResponse product = new ProductResponse().productId("prod-io").title("IO");
        FormItem formItem = FormItem.builder().file(new File("signed.pdf")).fileName("signed.pdf").build();

        DocumentContentControllerApi.UploadSignedContractMultipartForm request = onboardingUtils
                .buildUploadSignedContractRequest(onboarding, false, formItem, product,
                        DocumentType.INSTITUTION, Collections.emptyList(), 1)
                .await().indefinitely();

        assertEquals("onboarding-id", request.request.getOnboardingId());
        assertEquals(formItem.getFile(), request._file);
        assertEquals("signed.pdf", request.fileName);
        assertNull(request.request.getTemplatePath());
        assertNull(request.request.getTemplateVersion());
    }

    @Test
    void buildUploadSignedContractRequest_selectsTspContractTemplate() {
        Onboarding onboarding = new Onboarding();
        onboarding.setId("onboarding-id");
        onboarding.setInstitution(new it.pagopa.selfcare.onboarding.entity.Institution());
        onboarding.getInstitution().setInstitutionType(it.pagopa.selfcare.onboarding.common.InstitutionType.TSP);
        ProductResponse product = new ProductResponse().productId("prod-rtp").title("RTP");
        ContractTemplateConfig defaultContract = new ContractTemplateConfig()
                .contractType(ContractType.CONTRACT)
                .institutionType(org.openapi.quarkus.product_json.model.InstitutionType.DEFAULT)
                .path("default/path")
                .version("1");
        ContractTemplateConfig tspContract = new ContractTemplateConfig()
                .contractType(ContractType.CONTRACT)
                .institutionType(org.openapi.quarkus.product_json.model.InstitutionType.TSP)
                .path("tsp/path")
                .version("2");
        product.setContracts(java.util.List.of(defaultContract, tspContract));
        FormItem formItem = FormItem.builder().file(new File("signed.pdf")).fileName("signed.pdf").build();

        DocumentContentControllerApi.UploadSignedContractMultipartForm request = onboardingUtils
                .buildUploadSignedContractRequest(onboarding, false, formItem, product,
                        DocumentType.INSTITUTION, Collections.emptyList(), 1)
                .await().indefinitely();

        assertEquals("tsp/path", request.request.getTemplatePath());
        assertEquals("2", request.request.getTemplateVersion());
    }

    @ParameterizedTest
    @EnumSource(value = OnboardingStatus.class, names = {"TOBEVALIDATED", "PENDING_IN_REVIEW"})
    void buildUploadSignedContractRequest_requiresProductBeforeBuildingRequest(OnboardingStatus status) {
        // Given
        Onboarding onboarding = new Onboarding();
        onboarding.setStatus(status);
        onboarding.setInstitution(new it.pagopa.selfcare.onboarding.entity.Institution());
        onboarding.getInstitution().setInstitutionType(it.pagopa.selfcare.onboarding.common.InstitutionType.PA);
        FormItem formItem = FormItem.builder().file(new File("signed.pdf")).fileName("signed.pdf").build();

        // When
        NullPointerException failure = assertThrows(NullPointerException.class,
                () -> onboardingUtils.buildUploadSignedContractRequest(onboarding, false, formItem, null,
                        DocumentType.INSTITUTION, Collections.emptyList(), 1));

        // Then
        assertEquals("Product is required to build a signed contract request", failure.getMessage());
    }

    @Test
    void ensureSuccessfulDocumentResponse_shouldCompleteWhenResponseIs2xx() {
        //given
        Response response = Response.status(Response.Status.OK).build();

        //when
        UniAssertSubscriber<Void> subscriber = onboardingUtils
                .ensureSuccessfulDocumentResponse(Uni.createFrom().item(response), "upload signed contract", "onb-123")
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        //then
        subscriber.assertCompleted();
    }

    @Test
    void ensureSuccessfulDocumentResponse_shouldThrowInvalidRequestExceptionWhenProblemJsonReturned() {
        //given
        Response response = Response.status(Response.Status.BAD_REQUEST)
                .entity("{\"title\":\"002-1003\",\"detail\":\"Only CAdES allowed\"}")
                .build();

        //when
        UniAssertSubscriber<Void> subscriber = onboardingUtils
                .ensureSuccessfulDocumentResponse(Uni.createFrom().item(response), "upload signed contract", "onb-123")
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        //then
        subscriber.assertFailedWith(InvalidRequestException.class);
        Throwable failure = subscriber.getFailure();
        assertEquals("Only CAdES allowed", failure.getMessage());
        assertEquals("002-1003", ((InvalidRequestException) failure).getCode());
    }

    @Test
    void givenResponseWith413_whenEnsureSuccessfulDocumentResponse_thenThrowPayloadTooLargeException() {
        // given
        Response response = Response.status(Response.Status.REQUEST_ENTITY_TOO_LARGE).build();

        // when
        UniAssertSubscriber<Void> subscriber = onboardingUtils
                .ensureSuccessfulDocumentResponse(Uni.createFrom().item(response), "upload signed contract", "onb-123")
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        // then
        subscriber.assertFailedWith(PayloadTooLargeException.class);
        Throwable failure = subscriber.getFailure();
        assertEquals("Uploaded file exceeds allowed size", failure.getMessage());
        assertEquals("0140", ((PayloadTooLargeException) failure).getCode());
    }
}
