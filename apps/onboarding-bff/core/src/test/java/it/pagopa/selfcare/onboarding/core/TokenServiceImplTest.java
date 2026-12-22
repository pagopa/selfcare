package it.pagopa.selfcare.onboarding.core;


import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.connector.api.DocumentMsConnector;
import it.pagopa.selfcare.onboarding.connector.api.OnboardingMsConnector;
import it.pagopa.selfcare.onboarding.connector.api.PartyConnector;
import it.pagopa.selfcare.onboarding.connector.api.ProductMsConnector;
import it.pagopa.selfcare.onboarding.connector.exceptions.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.AvailableDocument;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.AvailableDocuments;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.InstitutionUpdate;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.OnboardingData;
import it.pagopa.selfcare.onboarding.connector.model.product.AttachmentTemplate;
import it.pagopa.selfcare.onboarding.connector.model.product.ContractTemplate;
import it.pagopa.selfcare.onboarding.connector.model.product.Product;
import it.pagopa.selfcare.onboarding.connector.model.product.RequiredDocumentModel;
import it.pagopa.selfcare.onboarding.connector.model.product.StorageOrigin;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatusCode;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class TokenServiceImplTest {

    @InjectMocks
    private TokenServiceImpl tokenService;

    @Mock
    private PartyConnector partyConnector;

    @Mock
    private OnboardingMsConnector onboardingMsConnector;

    @Mock
    private DocumentMsConnector documentMsConnector;

    @Mock
    private ProductAzureService productAzureService;

    @Mock
    private ProductMsConnector productMsConnector;


    @Test
    void shouldNotCompleteTokenV2WhenIdIsNull() {
        Executable executable = () -> tokenService.completeTokenV2(null, null);
        //then
        Exception e = Assertions.assertThrows(IllegalArgumentException.class, executable);
        Assertions.assertEquals("TokenId is required", e.getMessage());
        Mockito.verifyNoInteractions(partyConnector);
    }

    @Test
    void shouldCompleteTokenV2() throws IOException {
        //given
        String tokenId = "example";
        MockMultipartFile mockMultipartFile = new MockMultipartFile("example", new ByteArrayInputStream("example".getBytes(StandardCharsets.UTF_8)));
        doNothing().when(onboardingMsConnector).onboardingTokenComplete(anyString(), any());
        // when
        tokenService.completeTokenV2(tokenId, mockMultipartFile);
        //then
        verify(onboardingMsConnector, times(1))
                .onboardingTokenComplete(tokenId, mockMultipartFile);
    }

    @Test
    void shouldNotCompleteOnboardingUsersWhenIdIsNull() {
        Executable executable = () -> tokenService.completeOnboardingUsers(null, null);
        //then
        Exception e = Assertions.assertThrows(IllegalArgumentException.class, executable);
        Assertions.assertEquals("OnboardingId is required", e.getMessage());
        Mockito.verifyNoInteractions(partyConnector);
    }

    @Test
    void shouldCompleteOnboardingUsers() throws IOException {
        //given
        String tokenId = "example";
        MockMultipartFile mockMultipartFile = new MockMultipartFile("example", new ByteArrayInputStream("example".getBytes(StandardCharsets.UTF_8)));
        doNothing().when(onboardingMsConnector).onboardingUsersComplete(anyString(), any());
        // when
        tokenService.completeOnboardingUsers(tokenId, mockMultipartFile);
        //then
        verify(onboardingMsConnector, times(1))
                .onboardingUsersComplete(tokenId, mockMultipartFile);
    }

    @Test
    void verifyOnboarding() {
        //given
        final String onboardingId = "onboardingId";
        when(onboardingMsConnector.getOnboarding(onboardingId)).thenReturn(new OnboardingData());
        // when
        tokenService.verifyOnboarding(onboardingId);
        //then
        verify(onboardingMsConnector, times(1))
                .getOnboarding(onboardingId);
        verifyNoInteractions(productAzureService);
    }

    @Test
    void verifyOnboarding_setsExpirationDaysFromProduct() {
        //given
        final String onboardingId = "onboardingId";
        OnboardingData onboardingData = new OnboardingData();
        onboardingData.setProductId("prod-rtp");
        Product product = new Product();
        product.setExpirationDate(30);
        when(onboardingMsConnector.getOnboarding(onboardingId)).thenReturn(onboardingData);
        when(productAzureService.getProduct("prod-rtp", null)).thenReturn(product);
        // when
        OnboardingData result = tokenService.verifyOnboarding(onboardingId);
        //then
        assertEquals(30, result.getExpirationDays());
    }

    @Test
    void onboardingWithUserInfo() {
        //given
        final String onboardingId = "onboardingId";
        // when
        tokenService.getOnboardingWithUserInfo(onboardingId);
        //then
        verify(onboardingMsConnector, times(1))
                .getOnboardingWithUserInfo(onboardingId);
    }

    @Test
    void approveOnboarding() {
        //given
        String onboardingId = "example";
        String userUid = "userUid";
        doNothing().when(onboardingMsConnector).approveOnboarding(onboardingId,  userUid);
        // when
        tokenService.approveOnboarding(onboardingId, userUid);
        //then
        verify(onboardingMsConnector, times(1))
                .approveOnboarding(onboardingId, userUid);
    }

    @Test
    void rejectOnboarding() {
        //given
        final String onboardingId = "example";
        final String reason = "reason";
        final String userUid = "userUid";
        doNothing().when(onboardingMsConnector).rejectOnboarding(onboardingId, reason, userUid);
        // when
        tokenService.rejectOnboarding(onboardingId, reason, userUid);
        //then
        verify(onboardingMsConnector, times(1))
                .rejectOnboarding(onboardingId, reason, userUid);
    }

    @Test
    void getContract() {
        //given
        final String onboardingId = "onboardingId";
        // when
        tokenService.getContract(onboardingId);
        //then
        verify(documentMsConnector, times(1))
                .getContract(onboardingId);
    }

    @Test
    void getContractSigned() {
      final String onboardingId = "onboardingId";
      // when
      tokenService.getContractSigned(onboardingId);
      //then
      verify(documentMsConnector, times(1))
              .getContractSigned(onboardingId);
    }

    @Test
    void getAttachment() {
        // given
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        // when
        tokenService.getAttachment(onboardingId, filename);
        // then
        verify(documentMsConnector, times(1))
                .getAttachment(onboardingId, filename);
    }

    @Test
    void getTemplateAttachment() {
        //given
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        final String templatePath = "templatePath";
        final String productId = "productId";
        final OnboardingData onboardingData = mockAttachmentContext(onboardingId, productId, filename, templatePath);

        // when
        tokenService.getTemplateAttachment(onboardingId, filename);

        //then
        verify(documentMsConnector, times(1))
                .getTemplateAttachment(onboardingData, filename, templatePath);
    }

    @Test
    void getTemplateAttachment_fallsBackToDefaultInstitutionType() {
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        final String templatePath = "templatePath";
        final String productId = "productId";
        final OnboardingData onboardingData = mockAttachmentContext(onboardingId, productId, filename, templatePath);
        Product product = productAzureService.getProductValid(productId);
        product.setInstitutionContractMappings(Map.of(Product.CONTRACT_TYPE_DEFAULT,
                product.getInstitutionContractMappings().get(InstitutionType.AS.name())));

        tokenService.getTemplateAttachment(onboardingId, filename);

        verify(documentMsConnector, times(1))
                .getTemplateAttachment(onboardingData, filename, templatePath);
    }

    @Test
    void getTemplateAttachment_throwsNotFoundWhenInstitutionTypeHasNoTemplate() {
        final String onboardingId = "onboardingId";
        final String productId = "productId";
        mockAttachmentContext(onboardingId, productId, "filename", "templatePath");
        productAzureService.getProductValid(productId).setInstitutionContractMappings(Map.of());

        Assertions.assertThrows(ResourceNotFoundException.class,
                () -> tokenService.getTemplateAttachment(onboardingId, "filename"));
        verifyNoInteractions(documentMsConnector);
    }


    @Test
    void headAttachmentTest() {
        //given
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        when(documentMsConnector.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(204));

        // when
        HttpStatusCode result = tokenService.headAttachment(onboardingId, filename);

        //then
        verify(documentMsConnector, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
        assertTrue(result.is2xxSuccessful());
        assertFalse(result.is4xxClientError());
        assertFalse(result.is5xxServerError());
    }

    @Test
    void headAttachmentTest_shouldReturnFalse_whenFileNotExist() {
        //given
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        when(documentMsConnector.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(404));

        // when
        HttpStatusCode result = tokenService.headAttachment(onboardingId, filename);

        //then
        verify(documentMsConnector, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
        assertFalse(result.is2xxSuccessful());
        assertTrue(result.is4xxClientError());
        assertFalse(result.is5xxServerError());
    }

    @Test
    void headAttachmentTest_shouldReturnFalse_whenException() {
        //given
        final String onboardingId = "onboardingId";
        final String filename = "filename";

        when(documentMsConnector.headAttachment(onboardingId, filename)).thenReturn(HttpStatusCode.valueOf(500));

        // when
        HttpStatusCode result = tokenService.headAttachment(onboardingId, filename);

        //then
        verify(documentMsConnector, times(1))
                .headAttachment(eq("onboardingId"), eq("filename"));
        assertFalse(result.is2xxSuccessful());
        assertFalse(result.is4xxClientError());
        assertTrue(result.is5xxServerError());
    }

    @Test
    void uploadAttachment() throws IOException {
        //given
        final String tenantId = "AR";
        final String onboardingId = "onboardingId";
        final String filename = "filename";
        final String productId = "productId";
        final String templatePath = "templatePath";
        mockAttachmentContext(onboardingId, productId, filename, templatePath);
        MockMultipartFile mockMultipartFile = new MockMultipartFile("example", new ByteArrayInputStream("example".getBytes(StandardCharsets.UTF_8)));
        when(productMsConnector.getRequiredDocuments(anyString(), anyString(), anyString(), anyString())).thenReturn(List.of());
        // when
        tokenService.uploadAttachment(tenantId, onboardingId, mockMultipartFile, filename, null, null);
        //then
        verify(productMsConnector).getRequiredDocuments(tenantId, productId, InstitutionType.AS.name(), "SELC");
        verify(documentMsConnector, times(1))
                .uploadAttachment(eq(onboardingId), eq(mockMultipartFile), eq(filename), eq(productId),
                        argThat(template -> templatePath.equals(template.getTemplatePath())));
    }


    @Test
    void uploadAttachment_userStorage() throws IOException {
        //given
        final String tenantId = "AR";
        final String onboardingId = "onboardingId";
        final String attachmentName = "attachmentName";
        final String attachmentId = "statuto";
        final String attachmentDescription = "attachmentDescription";
        final String productId = "productId";
        final String templatePath = "templatePath";
        final String filename = "filename";
        final Integer maxDocumentsRequired = 3;

        mockAttachmentContext(onboardingId, productId, filename, templatePath);
        MockMultipartFile mockMultipartFile = new MockMultipartFile("example", new ByteArrayInputStream("example".getBytes(StandardCharsets.UTF_8)));

        RequiredDocumentModel requiredDocument = new RequiredDocumentModel();
        requiredDocument.setId(attachmentId);
        requiredDocument.setStorageOrigin(StorageOrigin.USER);
        requiredDocument.setMaxDocumentsRequired(maxDocumentsRequired);
        when(productMsConnector.getRequiredDocuments(anyString(), anyString(), anyString(), anyString()))
                .thenReturn(List.of(requiredDocument));

        // when
        tokenService.uploadAttachment(tenantId, onboardingId, mockMultipartFile, attachmentName, attachmentId, attachmentDescription);

        //then
        verify(productMsConnector).getRequiredDocuments(tenantId, productId, InstitutionType.AS.name(), "SELC");
        verify(documentMsConnector, times(1))
                .uploadUserAttachment(onboardingId, mockMultipartFile, productId, attachmentId,
                        attachmentDescription, attachmentName, maxDocumentsRequired);
        verify(documentMsConnector, Mockito.never())
                .uploadAttachment(anyString(), any(), anyString(), anyString(), any());
    }


    @Test
    void getAggregatesCsv() {
        //given
        final String onboardingId = "onboardingId";
        final String productId = "productId";
        // when
        tokenService.getAggregatesCsv(onboardingId, productId);
        //then
        verify(documentMsConnector, times(1))
                .getAggregatesCsv(onboardingId, productId);
    }

    private OnboardingData mockAttachmentContext(String onboardingId, String productId, String filename, String templatePath) {
        OnboardingData onboardingData = new OnboardingData();
        onboardingData.setInstitutionType(InstitutionType.AS);
        onboardingData.setProductId(productId);
        InstitutionUpdate institutionUpdate = new InstitutionUpdate();
        institutionUpdate.setOrigin("SELC");
        onboardingData.setInstitutionUpdate(institutionUpdate);

        AttachmentTemplate attachmentTemplate = new AttachmentTemplate();
        attachmentTemplate.setName(filename);
        attachmentTemplate.setTemplatePath(templatePath);

        ContractTemplate contractTemplate = new ContractTemplate();
        contractTemplate.setAttachments(List.of(attachmentTemplate));

        Product product = new Product();
        product.setId(productId);
        product.setInstitutionContractMappings(Map.of(InstitutionType.AS.name(), contractTemplate));

        when(onboardingMsConnector.getOnboarding(onboardingId)).thenReturn(onboardingData);
        Mockito.lenient().when(productAzureService.getProductValid(productId)).thenReturn(product);
        return onboardingData;
    }

    @Test
    void shouldNotGetAvailableDocumentsWhenOnboardingIdIsNull() {
        Executable executable = () -> tokenService.getAvailableDocuments(null);
        Exception e = Assertions.assertThrows(IllegalArgumentException.class, executable);
        Assertions.assertEquals("OnboardingId is required", e.getMessage());
        Mockito.verifyNoInteractions(documentMsConnector);
    }

    @Test
    void shouldGetAvailableDocuments() {
        // given
        String onboardingId = "onboarding-1";
        AvailableDocuments expected = new AvailableDocuments();
        AvailableDocument institutionContract = new AvailableDocument();
        institutionContract.setName("signed_contratto_adesione.pdf.p7m");
        institutionContract.setType("INSTITUTION");
        institutionContract.setOnboardingId(onboardingId);
        institutionContract.setRootOnboardingId(onboardingId);
        expected.setDocuments(List.of(institutionContract));
        when(documentMsConnector.getAvailableDocuments(onboardingId)).thenReturn(expected);

        // when
        AvailableDocuments actual = tokenService.getAvailableDocuments(onboardingId);

        // then
        Assertions.assertSame(expected, actual);
        Assertions.assertEquals(1, actual.getDocuments().size());
        Assertions.assertEquals("INSTITUTION", actual.getDocuments().get(0).getType());
        verify(documentMsConnector, times(1)).getAvailableDocuments(onboardingId);
        verifyNoMoreInteractions(documentMsConnector);
    }

    @Test
    void shouldGetAvailableDocumentsWhenContractNotAvailable() {
        // given
        String onboardingId = "onboarding-2";
        AvailableDocuments expected = new AvailableDocuments();
        expected.setDocuments(List.of()); // no signed contract nor attachments
        when(documentMsConnector.getAvailableDocuments(onboardingId)).thenReturn(expected);

        // when
        AvailableDocuments actual = tokenService.getAvailableDocuments(onboardingId);

        // then
        Assertions.assertNotNull(actual);
        Assertions.assertTrue(actual.getDocuments().isEmpty());
        verify(documentMsConnector, times(1)).getAvailableDocuments(onboardingId);
    }
}
