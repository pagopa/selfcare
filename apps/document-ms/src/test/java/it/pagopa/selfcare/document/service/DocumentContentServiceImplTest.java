package it.pagopa.selfcare.document.service;

import eu.europa.esig.dss.model.DSSDocument;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.mongodb.MongoTestResource;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.UniAssertSubscriber;
import it.pagopa.selfcare.azurestorage.AzureBlobClient;
import it.pagopa.selfcare.azurestorage.error.SelfcareAzureStorageException;
import it.pagopa.selfcare.azurestorage.error.SelfcareAzureStorageNotFoundException;
import it.pagopa.selfcare.document.config.DocumentMsConfig;
import it.pagopa.selfcare.document.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.document.exception.InternalException;
import it.pagopa.selfcare.document.exception.InvalidRequestException;
import it.pagopa.selfcare.document.exception.ResourceNotFoundException;
import it.pagopa.selfcare.document.exception.UpdateNotAllowedException;
import it.pagopa.selfcare.document.model.FormItem;
import it.pagopa.selfcare.document.model.StorageOrigin;
import it.pagopa.selfcare.document.model.dto.request.*;
import it.pagopa.selfcare.document.model.dto.response.CreatePdfResponse;
import it.pagopa.selfcare.document.model.entity.Document;
import it.pagopa.selfcare.document.repository.DocumentRepository;
import it.pagopa.selfcare.document.service.impl.DocumentContentServiceImpl;
import it.pagopa.selfcare.document.util.DocumentFileUtils;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.common.DocumentType;
import jakarta.inject.Inject;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.bson.types.ObjectId;
import org.jboss.resteasy.reactive.RestResponse;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@QuarkusTest
@QuarkusTestResource(value = MongoTestResource.class, restrictToAnnotatedClass = true)
class DocumentContentServiceImplTest {

    private static final String ONBOARDING_ID = "onboardingId";
    private static final String DOCUMENT_ID = new ObjectId().toHexString();
    private static final String INSTITUTION_DESCRIPTION = "Test Institution";
    private static final String PRODUCT_ID = "Product-123";
    private static final String CONTRACT_TEMPLATE_PATH = "templates/contract.html";
    private static final String CONTRACT_TEMPLATE_PDF_PATH = "templates/contract.pdf";
    private static final String ATTACHMENT_TEMPLATE_PATH = "templates/attachment.html";
    private static final String PRODUCT_NAME = "PagoPA";
    private static final String ATTACHMENT_NAME = "allegato-1";

    private static final AzureBlobClient azureBlobClient = mock(AzureBlobClient.class);

    @InjectMock DocumentRepository documentRepository;
    @InjectMock SignatureService signatureService;
    @InjectMock DocumentService documentService;
    @InjectMock DocumentMsConfig documentMsConfig;
    @InjectMock DocumentMsTelemetryService telemetryService;
    @InjectMock TenantBlobClientProvider blobClientProvider;
    @Inject DocumentContentService documentContentService;

    @BeforeEach
    void setupStorageRegistry() {
        reset(azureBlobClient);
        when(blobClientProvider.clientForCurrentTenant(nullable(StorageOrigin.class))).thenReturn(azureBlobClient);
        when(blobClientProvider.clientForCurrentTenant(anyString())).thenReturn(azureBlobClient);
    }

    // ---- retrieveContract ----

    @Test
    void retrieveContract_notSigned_shouldReturnOkResponse() {
        Document doc = buildDocument();
        File mockFile = mock(File.class);

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveContract(ONBOARDING_ID, false)
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    @Test
    void retrieveContract_signed_shouldReturnOkResponse() {
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");
        File mockFile = mock(File.class);

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf(doc.getContractSigned())).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveContract(ONBOARDING_ID, true)
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    // ---- retrieveContract edge cases ----

    @Test
    void retrieveContract_shouldUseSignedPath_whenIsSignedTrue() {
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract_signed.pdf");
        File mockFile = mock(File.class);

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf("/path/to/signed/contract_signed.pdf")).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveContract(ONBOARDING_ID, true)
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        verify(azureBlobClient).getFileAsPdf("/path/to/signed/contract_signed.pdf");
    }

    // ---- retrieveAttachment with buildAttachmentPath ----

    @Test
    void retrieveAttachment_shouldUseContractSignedPath_whenContractSignedIsNotNull() {
        Document doc = buildDocument();
        doc.setType(DocumentType.ATTACHMENT);
        doc.setAttachmentName("myAttachment");
        doc.setContractSigned("/path/to/signed/attachment.pdf");
        doc.setStorageOrigin(StorageOrigin.SYSTEM);
        File mockFile = mock(File.class);

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "myAttachment"))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf("/path/to/signed/attachment.pdf")).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveAttachment(ONBOARDING_ID, "myAttachment")
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        verify(azureBlobClient).getFileAsPdf("/path/to/signed/attachment.pdf");
    }

    @Test
    void retrieveAttachment_shouldBuildPath_whenContractSignedIsNull() {
        Document doc = buildDocument();
        doc.setType(DocumentType.ATTACHMENT);
        doc.setAttachmentName("myAttachment");
        doc.setContractSigned(null);
        doc.setContractFilename("attachment.pdf");
        doc.setStorageOrigin(StorageOrigin.SYSTEM);
        File mockFile = mock(File.class);

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "myAttachment"))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveAttachment(ONBOARDING_ID, "myAttachment")
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    // ---- retrieveAttachment ----

    @Test
    void retrieveAttachment_shouldReturnOkResponse() {
        Document doc = buildDocument();
        doc.setType(DocumentType.ATTACHMENT);
        doc.setAttachmentName("myAttachment");
        doc.setContractSigned("/path/to/attachment.pdf");
        doc.setStorageOrigin(StorageOrigin.SYSTEM);
        File mockFile = mock(File.class);

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "myAttachment"))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveAttachment(ONBOARDING_ID, "myAttachment")
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    @Test
    void retrieveAttachment_shouldReturnOkResponse_whenLegacyDocumentHasNoStorageOrigin() {
        Document doc = buildDocument();
        doc.setType(DocumentType.ATTACHMENT);
        doc.setAttachmentName("Addendum");
        doc.setContractSigned("parties/docs/onboardingId/attachments/signed_addendum.pdf");
        doc.setContractFilename("addendum.pdf");
        doc.setStorageOrigin(null);
        File mockFile = mock(File.class);

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "Addendum"))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.getFileAsPdf("parties/docs/onboardingId/attachments/signed_addendum.pdf")).thenReturn(mockFile);

        RestResponse<File> response = documentContentService.retrieveAttachment(ONBOARDING_ID, "Addendum")
                .await().indefinitely();

        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        assertEquals(DocumentContentServiceImpl.HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + "addendum.pdf",
                response.getHeaderString("Content-Disposition"));
    }

    @Test
    void retrieveAttachment_shouldThrowResourceNotFoundWhenDocumentIsNull() {
        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "missingAttachment"))
                .thenReturn(Uni.createFrom().nullItem());

        Uni<RestResponse<File>> uni = documentContentService.retrieveAttachment(ONBOARDING_ID, "missingAttachment");
        var awaiter = uni.await();

        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class, awaiter::indefinitely);
        assertNotNull(ex);
    }

    @Test
    void retrieveRelatedDocument_shouldReturnFileForMatchingOnboardingAndDocumentId() {
        // given
        String attachmentPath = "parties/docs/onboardingId/attachments/document.pdf";
        Document document = buildUserAttachment(DOCUMENT_ID, attachmentPath, "document.pdf");
        File file = mock(File.class);
        when(documentRepository.findRelatedDocument(ONBOARDING_ID, DOCUMENT_ID))
                .thenReturn(Uni.createFrom().item(document));
        when(azureBlobClient.getFileAsPdf(attachmentPath)).thenReturn(file);

        // when
        RestResponse<File> response = documentContentService
                .retrieveRelatedDocument(ONBOARDING_ID, DOCUMENT_ID)
                .await().indefinitely();

        // then
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        verify(azureBlobClient).getFileAsPdf(attachmentPath);
    }

    @Test
    void retrieveRelatedDocument_shouldThrowResourceNotFoundWhenDocumentDoesNotBelongToOnboarding() {
        // given
        when(documentRepository.findRelatedDocument(ONBOARDING_ID, DOCUMENT_ID))
                .thenReturn(Uni.createFrom().nullItem());

        // when / then
        assertThrows(ResourceNotFoundException.class, () -> documentContentService
                .retrieveRelatedDocument(ONBOARDING_ID, DOCUMENT_ID)
                .await().indefinitely());
    }

    // ---- retrieveTemplateAttachment ----

    @Test
    void retrieveTemplateAttachment_shouldReturnOkResponse() {
        File mockFile = mock(File.class);
        String templatePath = "templates/template.pdf";
        String attachmentName = "template.pdf";

        when(azureBlobClient.getFileAsPdf(templatePath)).thenReturn(mockFile);

        RestResponse<File> response =
            documentContentService
                .retrieveTemplateAttachment(
                    ONBOARDING_ID, templatePath, attachmentName, INSTITUTION_DESCRIPTION, PRODUCT_ID)
                .await()
                .indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    @Test
    void retrieveTemplateAttachment_shouldThrowResourceNotFoundWhenFileIsNull() {
        String templatePath = "templates/missing.pdf";
        String attachmentName = "missing.pdf";

        when(azureBlobClient.getFileAsPdf(templatePath)).thenReturn(null);

        var awaiter =
            documentContentService
                .retrieveTemplateAttachment(
                    ONBOARDING_ID, templatePath, attachmentName, INSTITUTION_DESCRIPTION, PRODUCT_ID)
                .await();

        ResourceNotFoundException ex = assertThrows(ResourceNotFoundException.class, awaiter::indefinitely);
        assertNotNull(ex);
    }

    // ---- retrieveTemplateAttachment with signDocument ----

    @Test
    void retrieveTemplateAttachment_shouldCallSignDocument() {
        File mockFile = mock(File.class);
        File signedFile = mock(File.class);
        String templatePath = "templates/template.pdf";
        String attachmentName = "template.pdf";

        when(azureBlobClient.getFileAsPdf(templatePath)).thenReturn(mockFile);
        when(signatureService.signDocument(mockFile, INSTITUTION_DESCRIPTION, PRODUCT_ID))
                .thenReturn(Uni.createFrom().item(signedFile));

        RestResponse<File> response = documentContentService
                .retrieveTemplateAttachment(ONBOARDING_ID, templatePath, attachmentName, INSTITUTION_DESCRIPTION, PRODUCT_ID)
                .await().indefinitely();

        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        verify(signatureService).signDocument(mockFile, INSTITUTION_DESCRIPTION, PRODUCT_ID);
    }

    @Test
    void retrieveTemplateAttachment_shouldPropagateError_whenSignDocumentFails() {
        File mockFile = mock(File.class);
        String templatePath = "templates/template.pdf";
        String attachmentName = "template.pdf";

        when(azureBlobClient.getFileAsPdf(templatePath)).thenReturn(mockFile);
        when(signatureService.signDocument(mockFile, INSTITUTION_DESCRIPTION, PRODUCT_ID))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("Sign failed")));

        var awaiter = documentContentService
                .retrieveTemplateAttachment(ONBOARDING_ID, templatePath, attachmentName, INSTITUTION_DESCRIPTION, PRODUCT_ID)
                .await();

        assertThrows(RuntimeException.class, awaiter::indefinitely);
    }

    // ---- retrieveSignedFile ----

    @Test
    void retrieveSignedFile_shouldReturnOkResponse_whenContractSignedIsPdf() throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");
        File tempPdf = createTempPdf();

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(tempPdf);

        // when
        RestResponse<File> response = documentContentService.retrieveSignedFile(ONBOARDING_ID, false)
                .await().indefinitely();

        // then
        assertNotNull(response);
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
    }

    @Test
    void retrieveSignedFile_shouldPropagateNotFound_whenNoCurrentContractExists() {
        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID)).thenReturn(Uni.createFrom().nullItem());

        assertThrows(ResourceNotFoundException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    @Test
    void retrieveSignedFile_shouldPropagateFailure_whenAzureStorageThrowsException() {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(anyString()))
                .thenThrow(new SelfcareAzureStorageException("Storage error", "500"));

        // when
        assertThrows(SelfcareAzureStorageException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    @Test
    void retrieveSignedFile_shouldPropagateNotFound_whenBlobIsMissing() {
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");
        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(anyString()))
                .thenThrow(new SelfcareAzureStorageNotFoundException("Blob not found", "0000", null));

        assertThrows(SelfcareAzureStorageNotFoundException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    @Test
    void retrieveSignedFile_shouldFailWithInternalException_whenPdfIsInvalid() throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");
        File invalidFile = Files.createTempFile("invalid", ".pdf").toFile();
        Files.write(invalidFile.toPath(), "not-a-pdf-content".getBytes());

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(anyString())).thenReturn(invalidFile);

        // when
        InternalException failure = assertThrows(InternalException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
        assertEquals("Stored signed contract cannot be processed", failure.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retrieveSignedFile_shouldDecodeBase64P7mBeforeValidation(boolean downloadP7MFile) throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
        File tempP7m = Files.createTempFile("signed-contract", ".p7m").toFile();
        byte[] cms = {0x30, 0x03, 0x06, 0x01, 0x2a};
        String encodedCms = Base64.getEncoder().encodeToString(cms);
        Files.writeString(tempP7m.toPath(), encodedCms.substring(0, 4) + "\r\n" + encodedCms.substring(4));
        File extractedPdf = createTempPdf();

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(tempP7m);
        when(signatureService.verifySignature(tempP7m)).thenAnswer(invocation -> {
            assertArrayEquals(cms, Files.readAllBytes(tempP7m.toPath()));
            return true;
        });
        when(signatureService.extractFile(tempP7m)).thenReturn(extractedPdf);

        // when
        RestResponse<File> response = documentContentService.retrieveSignedFile(ONBOARDING_ID, downloadP7MFile)
                .await().indefinitely();

        // then
        assertEquals(RestResponse.Status.OK.getStatusCode(), response.getStatus());
        assertSame(downloadP7MFile ? tempP7m : extractedPdf, response.getEntity());
        assertArrayEquals(cms, Files.readAllBytes(tempP7m.toPath()));
        verify(signatureService).verifySignature(tempP7m);
        verify(signatureService).extractFile(tempP7m);
    }

    @Test
    void retrieveSignedFile_shouldLeaveNonBase64CmsFilesUnchanged() throws IOException {
        byte[][] contents = {
                {0x30, 0x03, 0x06, 0x01, 0x2a},
                new byte[0],
                " \r\n".getBytes(StandardCharsets.US_ASCII),
                "A===".getBytes(StandardCharsets.US_ASCII),
                Base64.getEncoder().encode("not CMS".getBytes(StandardCharsets.US_ASCII))
        };
        File extractedPdf = createTempPdf();

        for (byte[] content : contents) {
            Document doc = buildDocument();
            doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
            File storedFile = Files.createTempFile("signed-contract", ".p7m").toFile();
            Files.write(storedFile.toPath(), content);

            when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                    .thenReturn(Uni.createFrom().item(doc));
            when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(storedFile);
            when(signatureService.verifySignature(storedFile)).thenReturn(true);
            when(signatureService.extractFile(storedFile)).thenReturn(extractedPdf);

            RestResponse<File> response = documentContentService.retrieveSignedFile(ONBOARDING_ID, false)
                    .await().indefinitely();

            assertSame(extractedPdf, response.getEntity());
            assertArrayEquals(content, Files.readAllBytes(storedFile.toPath()));
        }
    }

    @Test
    void retrieveSignedFile_shouldFailWithInternalException_whenStoredContractCannotBeRead() throws IOException {
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
        File missingFile = Files.createTempFile("signed-contract", ".p7m").toFile();
        Files.delete(missingFile.toPath());

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(missingFile);

        var awaiter = documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await();
        InternalException failure = assertThrows(InternalException.class, awaiter::indefinitely);
        assertEquals("Stored signed contract cannot be processed", failure.getMessage());
    }

    // ---- isPdfValid (static method) ----

    @Test
    void isPdfValid_shouldNotThrow_whenPdfIsValid() throws IOException {
        File validPdf = createTempPdf();
        assertDoesNotThrow(() -> DocumentFileUtils.isPdfValid(validPdf));
    }

    @Test
    void isPdfValid_shouldThrowInvalidRequestException_whenPdfHasNoPages() throws IOException {
        File emptyPdf = Files.createTempFile("empty", ".pdf").toFile();
        emptyPdf.deleteOnExit();
        try (PDDocument pdf = new PDDocument()) {
            pdf.save(emptyPdf);
        }
        assertThrows(InvalidRequestException.class, () -> DocumentFileUtils.isPdfValid(emptyPdf));
    }

    @Test
    void isPdfValid_shouldThrowInvalidRequestException_whenFileIsNotPdf() throws IOException {
        File invalidFile = Files.createTempFile("invalid", ".pdf").toFile();
        invalidFile.deleteOnExit();
        Files.write(invalidFile.toPath(), "this is not a pdf".getBytes());
        assertThrows(InvalidRequestException.class, () -> DocumentFileUtils.isPdfValid(invalidFile));
    }

    @Test
    void isPdfValid_shouldThrowInvalidRequestException_whenFileDoesNotExist() {
        File nonExistentFile = new File("/non/existent/path/file.pdf");
        assertThrows(InvalidRequestException.class, () -> DocumentFileUtils.isPdfValid(nonExistentFile));
    }

    // ---- retrieveSignedFile edge cases ----

    @Test
    void retrieveSignedFile_shouldFailWithInternalException_whenP7mExtractionFails() throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
        File tempP7m = createTempPdf();

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(tempP7m);
        when(signatureService.verifySignature(any(File.class))).thenReturn(true);
        when(signatureService.extractFile(any(File.class)))
                .thenThrow(new ResourceNotFoundException("Original document not found"));

        // when
        assertThrows(InternalException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    @Test
    void retrieveSignedFile_shouldFailWithInternalException_whenExtractedPdfFromP7mIsInvalid() throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
        File tempP7m = createTempPdf();
        File invalidPdf = Files.createTempFile("invalid", ".pdf").toFile();
        Files.write(invalidPdf.toPath(), "not-a-pdf".getBytes());

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(tempP7m);
        when(signatureService.verifySignature(any(File.class))).thenReturn(true);
        when(signatureService.extractFile(any(File.class))).thenReturn(invalidPdf);

        // when
        assertThrows(InternalException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retrieveSignedFile_shouldFailWithInternalException_whenP7mSignatureVerificationFails(boolean downloadP7mFile) throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf.p7m");
        File tempP7m = createTempPdf();

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(tempP7m);
        when(signatureService.verifySignature(any(File.class)))
                .thenThrow(new InvalidRequestException("Document format not recognized/handled"));

        // when
        assertThrows(InternalException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, downloadP7mFile).await().indefinitely());
    }

    // ---- retrieveSignedFile with PDF validation ----

    @Test
    void retrieveSignedFile_shouldFailWithInternalException_whenPdfHasInvalidContent() throws IOException {
        // given
        Document doc = buildDocument();
        doc.setContractSigned("/path/to/signed/contract.pdf");
        File invalidPdf = Files.createTempFile("invalid", ".pdf").toFile();
        Files.write(invalidPdf.toPath(), "not-a-valid-pdf".getBytes());

        when(documentRepository.findCurrentSignedContract(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(doc));
        when(azureBlobClient.retrieveFile(doc.getContractSigned())).thenReturn(invalidPdf);

        // when
        assertThrows(InternalException.class, () ->
                documentContentService.retrieveSignedFile(ONBOARDING_ID, false).await().indefinitely());
    }

    // ---- uploadAttachment ----

    @Test
    void uploadAttachment_shouldCompleteSuccessfully_whenAttachmentDoesNotExist() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder()
                .file(tempFile)
                .fileName("attachment.pdf")
                .build();

        DocumentBuilderRequest request = DocumentBuilderRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .documentType(DocumentType.ATTACHMENT)
                .attachmentName("myAttachment")
                .templatePath("templates/template.pdf")
                .templateVersion("1.0")
                .build();

        Document persistedDoc = buildDocument();
        persistedDoc.setType(DocumentType.ATTACHMENT);
        persistedDoc.setAttachmentName("myAttachment");
        persistedDoc.setContractFilename("signed_template.pdf");
        persistedDoc.setContractSigned("/parties/docs/" + ONBOARDING_ID + "/attachments/signed_template.pdf");

        // existsAttachment → returns false (attachment does not exist)
        when(documentService.existsAttachment(ONBOARDING_ID, "myAttachment"))
                .thenReturn(Uni.createFrom().item(false));
        // getTemplateAndVerifyDigest → template file from Azure
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(tempFile);
        // persist attachment
        when(documentRepository.persist(any(Document.class)))
                .thenReturn(Uni.createFrom().item(persistedDoc));
        // signatureService stubs
        when(signatureService.verifySignature(any(File.class))).thenReturn(true);
        when(signatureService.extractPdfFromSignedContainer(any(), any()))
                .thenAnswer(inv -> inv.getArgument(1, DSSDocument.class));
        when(signatureService.computeDigestOfSignedRevision(any(), any()))
                .thenReturn("same-digest");

        var awaiter = documentContentService.uploadAttachment(request, formItem).await();
        assertDoesNotThrow(awaiter::indefinitely);
    }

    @Test
    void uploadAttachment_shouldThrowUpdateNotAllowedException_whenAttachmentAlreadyExists() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder()
                .file(tempFile)
                .fileName("attachment.pdf")
                .build();

        DocumentBuilderRequest request = DocumentBuilderRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .documentType(DocumentType.ATTACHMENT)
                .attachmentName("myAttachment")
                .templatePath("templates/template.pdf")
                .templateVersion("1.0")
                .build();

        // existsAttachment → returns true (attachment already exists)
        when(documentService.existsAttachment(ONBOARDING_ID, "myAttachment"))
                .thenReturn(Uni.createFrom().item(true));

        var awaiter = documentContentService.uploadAttachment(request, formItem).await();
        assertThrows(UpdateNotAllowedException.class, awaiter::indefinitely);
    }

    // ---- uploadAttachment with P7M file ----

    @Test
    void uploadAttachment_shouldCompleteSuccessfully_withP7MFile() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder()
                .file(tempFile)
                .fileName("attachment.pdf.p7m")
                .build();

        DocumentBuilderRequest request = DocumentBuilderRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .documentType(DocumentType.ATTACHMENT)
                .attachmentName("myAttachment")
                .templatePath("templates/template.pdf")
                .templateVersion("1.0")
                .build();

        Document persistedDoc = buildDocument();
        persistedDoc.setType(DocumentType.ATTACHMENT);
        persistedDoc.setAttachmentName("myAttachment");
        persistedDoc.setContractFilename("signed_template.pdf.p7m");
        persistedDoc.setContractSigned("/parties/docs/" + ONBOARDING_ID + "/attachments/signed_template.pdf.p7m");

        when(documentService.existsAttachment(ONBOARDING_ID, "myAttachment"))
                .thenReturn(Uni.createFrom().item(false));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(tempFile);
        when(documentRepository.persist(any(Document.class)))
                .thenReturn(Uni.createFrom().item(persistedDoc));
        when(signatureService.isSignatureVerificationEnabled()).thenReturn(false);
        when(signatureService.extractPdfFromSignedContainer(any(), any()))
                .thenAnswer(inv -> inv.getArgument(1, DSSDocument.class));
        when(signatureService.computeDigestOfSignedRevision(any(), any()))
                .thenReturn("same-digest");
        when(signatureService.verifyUploadedFileDigest(any(), any(), anyBoolean()))
                .thenReturn("uploaded-digest");

        var awaiter = documentContentService.uploadAttachment(request, formItem).await();
        assertDoesNotThrow(awaiter::indefinitely);

        // Verify the document filename ends with .p7m
        assertTrue(persistedDoc.getContractFilename().endsWith(".p7m"));
    }

    @Test
    void uploadAttachment_shouldVerifySignature_whenSignatureVerificationEnabled() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder()
                .file(tempFile)
                .fileName("attachment.pdf")
                .build();

        DocumentBuilderRequest request = DocumentBuilderRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .documentType(DocumentType.ATTACHMENT)
                .attachmentName("myAttachment")
                .templatePath("templates/template.pdf")
                .templateVersion("1.0")
                .build();

        Document persistedDoc = buildDocument();
        persistedDoc.setType(DocumentType.ATTACHMENT);
        persistedDoc.setAttachmentName("myAttachment");

        when(documentService.existsAttachment(ONBOARDING_ID, "myAttachment"))
                .thenReturn(Uni.createFrom().item(false));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(tempFile);
        when(documentRepository.persist(any(Document.class)))
                .thenReturn(Uni.createFrom().item(persistedDoc));
        when(signatureService.isSignatureVerificationEnabled()).thenReturn(true);
        when(signatureService.verifySignature(any(File.class))).thenReturn(true);
        when(signatureService.extractPdfFromSignedContainer(any(), any()))
                .thenAnswer(inv -> inv.getArgument(1, DSSDocument.class));
        when(signatureService.computeDigestOfSignedRevision(any(), any()))
                .thenReturn("same-digest");
        when(signatureService.verifyUploadedFileDigest(any(), any(), anyBoolean()))
                .thenReturn("uploaded-digest");

        var awaiter = documentContentService.uploadAttachment(request, formItem).await();
        assertDoesNotThrow(awaiter::indefinitely);

        verify(signatureService).verifySignature(tempFile);
    }

    // ---- uploadUserAttachment ----

    @Test
    void uploadUserAttachment_shouldPersistAndUpload_whenSingleInstanceAndNoExisting() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder().file(tempFile).fileName("statuto.pdf").build();

        UserAttachmentRequest request = UserAttachmentRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .attachmentName("statuto.pdf")
                .attachmentId("statuto")
                .maxDocumentsRequired(1)
                .build();

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "statuto"))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentRepository.persist(any(Document.class)))
                .thenAnswer(inv -> Uni.createFrom().item(inv.getArgument(0, Document.class)));
        when(azureBlobClient.uploadFile(anyString(), anyString(), any(byte[].class)))
                .thenReturn("/parties/docs/" + ONBOARDING_ID + "/attachments/statuto.pdf");
        when(documentRepository.updateAttachmentPathById(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(1L));

        assertDoesNotThrow(() -> documentContentService.uploadUserAttachment(request, formItem)
                .await().indefinitely());

        verify(documentRepository).persist(any(Document.class));
        verify(azureBlobClient).uploadFile(anyString(), eq("statuto.pdf"), any(byte[].class));
        verify(documentRepository).updateAttachmentPathById(anyString(),
                eq("/parties/docs/" + ONBOARDING_ID + "/attachments/statuto.pdf"));
        verify(documentRepository, never()).touchUpdatedAtById(anyString());
    }

    @Test
    void uploadUserAttachment_shouldOverwrite_whenSingleInstanceAndAlreadyExists() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder().file(tempFile).fileName("statuto.pdf").build();

        UserAttachmentRequest request = UserAttachmentRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .attachmentName("statuto")
                .attachmentId("statuto")
                .maxDocumentsRequired(1)
                .build();

        Document existing = buildDocument();
        existing.setAttachmentName("statuto");
        existing.setAttachmentPath("/parties/docs/" + ONBOARDING_ID + "/attachments/statuto.pdf");

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "statuto"))
                .thenReturn(Uni.createFrom().item(existing));
        when(azureBlobClient.uploadFilePath(eq(existing.getAttachmentPath()), any(byte[].class)))
                .thenReturn(existing.getAttachmentPath());
        when(documentRepository.touchUpdatedAtById(existing.getId()))
                .thenReturn(Uni.createFrom().item(1L));

        assertDoesNotThrow(() -> documentContentService.uploadUserAttachment(request, formItem)
                .await().indefinitely());

        verify(azureBlobClient).uploadFilePath(eq(existing.getAttachmentPath()), any(byte[].class));
        verify(documentRepository).touchUpdatedAtById(existing.getId());
        verify(documentRepository, never()).persist(any(Document.class));
        verify(documentRepository, never()).updateAttachmentPathById(anyString(), anyString());
    }

    @Test
    void uploadUserAttachment_shouldPersistWithSuffix_whenMultiInstanceWithinCap() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder().file(tempFile).fileName("attestazione.pdf").build();

        UserAttachmentRequest request = UserAttachmentRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .attachmentName("attestazione-gsp-2.pdf")
                .attachmentId("attestazione-gsp")
                .maxDocumentsRequired(3)
                .build();

        when(documentRepository.countUserAttachmentsByDocumentId(ONBOARDING_ID, "attestazione-gsp"))
                .thenReturn(Uni.createFrom().item(1L));
        when(documentRepository.persist(any(Document.class)))
                .thenAnswer(inv -> Uni.createFrom().item(inv.getArgument(0, Document.class)));
        when(azureBlobClient.uploadFile(anyString(), anyString(), any(byte[].class)))
                .thenReturn("/parties/docs/" + ONBOARDING_ID + "/attachments/attestazione-gsp-2.pdf");
        when(documentRepository.updateAttachmentPathById(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(1L));

        assertDoesNotThrow(() -> documentContentService.uploadUserAttachment(request, formItem)
                .await().indefinitely());

        verify(azureBlobClient).uploadFile(anyString(), eq("attestazione-gsp-2.pdf"), any(byte[].class));
        verify(documentRepository).persist(argThat((Document doc) ->
          "attestazione-gsp-2.pdf".equals(doc.getAttachmentName())));
    }

    @Test
    void uploadUserAttachment_shouldFail_whenMaxCapReached() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder().file(tempFile).fileName("attestazione.pdf").build();

        UserAttachmentRequest request = UserAttachmentRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .attachmentName("attestazione-gsp")
                .attachmentId("attestazione-gsp")
                .maxDocumentsRequired(3)
                .build();

        when(documentRepository.countUserAttachmentsByDocumentId(ONBOARDING_ID, "attestazione-gsp"))
                .thenReturn(Uni.createFrom().item(3L));

        var awaiter = documentContentService.uploadUserAttachment(request, formItem).await();
        assertThrows(UpdateNotAllowedException.class, awaiter::indefinitely);

        verify(documentRepository, never()).persist(any(Document.class));
        verify(azureBlobClient, never()).uploadFile(anyString(), anyString(), any(byte[].class));
    }

    @Test
    void uploadUserAttachment_shouldRollbackDbRecord_whenAzureUploadFails() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder().file(tempFile).fileName("statuto.pdf").build();

        UserAttachmentRequest request = UserAttachmentRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .attachmentName("statuto")
                .attachmentId("statuto")
                .maxDocumentsRequired(1)
                .build();

        when(documentRepository.findAttachment(ONBOARDING_ID, DocumentType.ATTACHMENT.name(), "statuto"))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentRepository.persist(any(Document.class)))
                .thenAnswer(inv -> Uni.createFrom().item(inv.getArgument(0, Document.class)));
        when(azureBlobClient.uploadFile(anyString(), anyString(), any(byte[].class)))
                .thenThrow(new RuntimeException("Azure down"));
        when(documentRepository.deleteDocument(anyString()))
                .thenReturn(Uni.createFrom().item(true));

        var awaiter = documentContentService.uploadUserAttachment(request, formItem).await();
        assertThrows(Exception.class, awaiter::indefinitely);

        verify(documentRepository).deleteDocument(anyString());
    }

    // ---- getTemplateDigest ----

    @Test
    void getTemplateDigest_shouldThrowNullPointerException_whenTemplatePathIsNull() {
        assertThrows(NullPointerException.class, () ->
                ((DocumentContentServiceImpl) documentContentService).getTemplateDigest(null));
    }

    @Test
    void getTemplateDigest_shouldReturnDigest_whenTemplateExists() throws IOException {
        File tempPdf = createTempPdf();
        String templatePath = "templates/template.pdf";

        when(azureBlobClient.getFileAsPdf(templatePath)).thenReturn(tempPdf);
        when(signatureService.extractPdfFromSignedContainer(any(), any()))
                .thenAnswer(inv -> inv.getArgument(1, DSSDocument.class));
        when(signatureService.computeDigestOfSignedRevision(any(), any()))
                .thenReturn("computed-digest-value");

        String digest = ((DocumentContentServiceImpl) documentContentService).getTemplateDigest(templatePath);

        assertNotNull(digest);
        assertEquals("computed-digest-value", digest);
        verify(azureBlobClient).getFileAsPdf(templatePath);
        verify(signatureService).computeDigestOfSignedRevision(any(), any());
    }



    // ---- uploadAttachment when upload to Azure fails ----

    @Test
    void uploadAttachment_shouldThrowInternalException_whenAzureUploadFails() throws IOException {
        File tempFile = createTempPdf();
        FormItem formItem = FormItem.builder()
                .file(tempFile)
                .fileName("attachment.pdf")
                .build();

        DocumentBuilderRequest request = DocumentBuilderRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .productId("prod-io")
                .documentType(DocumentType.ATTACHMENT)
                .attachmentName("myAttachment")
                .templatePath("templates/template.pdf")
                .templateVersion("1.0")
                .build();

        Document persistedDoc = buildDocument();
        persistedDoc.setType(DocumentType.ATTACHMENT);
        persistedDoc.setAttachmentName("myAttachment");
        persistedDoc.setContractFilename("signed_template.pdf");
        persistedDoc.setContractSigned("/parties/docs/" + ONBOARDING_ID + "/attachments/signed_template.pdf");

        when(documentService.existsAttachment(ONBOARDING_ID, "myAttachment"))
                .thenReturn(Uni.createFrom().item(false));
        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(tempFile);
        when(documentRepository.persist(any(Document.class)))
                .thenReturn(Uni.createFrom().item(persistedDoc));
        when(signatureService.isSignatureVerificationEnabled()).thenReturn(false);
        when(signatureService.extractPdfFromSignedContainer(any(), any()))
                .thenAnswer(inv -> inv.getArgument(1, DSSDocument.class));
        when(signatureService.computeDigestOfSignedRevision(any(), any()))
                .thenReturn("same-digest");
        when(signatureService.verifyUploadedFileDigest(any(), any(), anyBoolean()))
                .thenReturn("uploaded-digest");
        doThrow(new SelfcareAzureStorageException("Upload failed", "500"))
                .when(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));

        var awaiter = documentContentService.uploadAttachment(request, formItem).await();
        assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
    }


    // ---- retrieveAggregatesCsv ----
    @Test
    void retrieveAggregatesCsv() {
        final String onboardingId = "onboardingId";
        final String productId = "productId";

        when(azureBlobClient.getFileAsPdf(anyString())).thenReturn(new File("fileName"));

        UniAssertSubscriber<RestResponse<File>> subscriber = documentContentService.retrieveAggregatesCsv(onboardingId, productId)
                .subscribe().withSubscriber(UniAssertSubscriber.create());

        RestResponse<File> actual = subscriber.awaitItem().getItem();
        Assertions.assertNotNull(actual);
        Assertions.assertEquals(RestResponse.Status.OK.getStatusCode(), actual.getStatus());
    }

    // ---- uploadAggregatesCsv ----

    @Test
    void uploadAggregatesCsv_shouldStoreFileOnAzure() throws IOException {
        File csvFile = Files.createTempFile("aggregates", ".csv").toFile();
        csvFile.deleteOnExit();
        Files.write(csvFile.toPath(), "header1,header2".getBytes());

        UploadAggregateCsvRequest request = new UploadAggregateCsvRequest();
        request.setOnboardingId(ONBOARDING_ID);
        request.setProductId(PRODUCT_ID);
        request.setCsv(Files.newInputStream(csvFile.toPath()));

        when(documentMsConfig.getAggregatesPath()).thenReturn("aggregates/");

        var awaiter = documentContentService.uploadAggregatesCsv(request).await();

        assertDoesNotThrow(awaiter::indefinitely);
        verify(azureBlobClient)
                .uploadFile(eq("aggregates/" + ONBOARDING_ID + "/" + PRODUCT_ID), eq("aggregates.csv"), any(byte[].class));
    }

    @Test
    void uploadAggregatesCsv_shouldThrowInternalException_whenAzureUploadFails() throws IOException {
        File csvFile = Files.createTempFile("aggregates", ".csv").toFile();
        csvFile.deleteOnExit();
        Files.write(csvFile.toPath(), "content".getBytes());

        UploadAggregateCsvRequest request = new UploadAggregateCsvRequest();
        request.setOnboardingId(ONBOARDING_ID);
        request.setProductId(PRODUCT_ID);
        request.setCsv(Files.newInputStream(csvFile.toPath()));

        when(documentMsConfig.getAggregatesPath()).thenReturn("aggregates/");
        doThrow(new RuntimeException("upload error"))
                .when(azureBlobClient)
                .uploadFile(anyString(), anyString(), any());

        var awaiter = documentContentService.uploadAggregatesCsv(request).await();

        assertThrows(InternalException.class, awaiter::indefinitely);
        verify(azureBlobClient, times(4))
                .uploadFile(eq("aggregates/" + ONBOARDING_ID + "/" + PRODUCT_ID), eq("aggregates.csv"), any(byte[].class));
    }

    // ---- helper ----

    private Document buildDocument() {
        Document doc = new Document();
        doc.setId(DOCUMENT_ID);
        doc.setOnboardingId(ONBOARDING_ID);
        doc.setProductId("prod-io");
        doc.setContractFilename("contract.pdf");
        doc.setType(DocumentType.INSTITUTION);
        return doc;
    }

    private File createTempPdf() throws IOException {
        File tempFile = Files.createTempFile("test-contract", ".pdf").toFile();
        tempFile.deleteOnExit();
        try (PDDocument pdf = new PDDocument()) {
            pdf.addPage(new PDPage());
            pdf.save(tempFile);
        }
        return tempFile;
    }

    // ============================================
    // createContractPdf - Success scenarios
    // ============================================

    @Test
    void createContractPdf_shouldReturnSuccess_whenValidRequestWithHtmlTemplate() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
        assertNotNull(response.getStoragePath());
        assertNotNull(response.getFilename());
        assertTrue(response.getFilename().contains(PRODUCT_NAME.replace(" ", "_")));
        verify(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));
    }

    @Test
    void createContractPdf_shouldReturnSuccess_whenValidRequestWithPdfTemplate() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setContractTemplatePath(CONTRACT_TEMPLATE_PDF_PATH);
        File pdfTemplate = createTempPdf();
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsPdf(CONTRACT_TEMPLATE_PDF_PATH)).thenReturn(pdfTemplate);
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
        assertNotNull(response.getStoragePath());
        verify(azureBlobClient).getFileAsPdf(CONTRACT_TEMPLATE_PDF_PATH);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withPSPInstitutionType() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pagopa");
        request.getInstitution().setInstitutionType(InstitutionType.PSP);
        request.getInstitution().setPaymentServiceProvider(buildPaymentServiceProviderData());
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pagopa")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withPRVInstitutionType() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pagopa");
        request.getInstitution().setInstitutionType(InstitutionType.PRV);
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pagopa")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withGPUInstitutionType() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pagopa");
        request.getInstitution().setInstitutionType(InstitutionType.GPU);
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pagopa")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withPRV_PFInstitutionType() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pagopa");
        request.getInstitution().setInstitutionType(InstitutionType.PRV_PF);
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pagopa")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withECInstitutionType() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pagopa");
        request.getInstitution().setInstitutionType(InstitutionType.PA);
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pagopa")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withProdIO() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-io");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-io")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withProdIOPremium() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-io-premium");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-io-premium")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withProdIOSign() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-io-sign");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-io-sign")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withProdPN() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-pn");
        request.setBilling(BillingPdfData.builder().vatNumber("123").recipientCode("ABC").build());
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-pn")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withProdInterop() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-interop");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-interop")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withDashboardPSP() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-dashboard-psp");
        request.getInstitution().setInstitutionType(InstitutionType.PSP);
        request.getInstitution().setPaymentServiceProvider(buildPaymentServiceProviderData());
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-dashboard-psp")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withIdpayMerchant() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setProductId("prod-idpay-merchant");
        request.getInstitution().setInstitutionType(InstitutionType.PRV);
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq("prod-idpay-merchant")))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withDelegates() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setDelegates(List.of(
                buildValidUserPdfData("delegate-1", "DLGTAX001"),
                buildValidUserPdfData("delegate-2", "DLGTAX002")
        ));
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withAggregator() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setIsAggregator(true);
        request.setAggregatesCsvBaseUrl("https://example.com/aggregates");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createContractPdf_shouldReturnSuccess_withPricingPlan() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        request.setPricingPlan("C1");
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));

        CreatePdfResponse response = documentContentService.createContractPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    // ============================================
    // createContractPdf - Error scenarios
    // ============================================

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void createContractPdf_shouldThrowInvalidRequest_whenInstitutionDescriptionIsBlank(String description) {
        ContractPdfRequest request = buildValidContractRequest();
        request.getInstitution().setDescription(description);

        var awaiter = documentContentService.createContractPdf(request).await();
        InvalidRequestException ex = assertThrows(InvalidRequestException.class, awaiter::indefinitely);
        assertEquals("002-1009", ex.getCode());
        assertTrue(ex.getMessage().contains(ONBOARDING_ID));
        verifyNoInteractions(azureBlobClient, signatureService);
    }

    @Test
    void createContractPdf_shouldThrowInternalException_whenTemplateLoadFails() {
        ContractPdfRequest request = buildValidContractRequest();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH))
                .thenThrow(new SelfcareAzureStorageException("Template not found", "404"));

        var awaiter = documentContentService.createContractPdf(request).await();
        assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
    }

    @Test
    void createContractPdf_shouldThrowInternalException_whenSignatureFails() {
        ContractPdfRequest request = buildValidContractRequest();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("Signature failed")));

        var awaiter = documentContentService.createContractPdf(request).await();
        assertThrows(RuntimeException.class, awaiter::indefinitely);
    }

    @Test
    void createContractPdf_shouldThrowException_whenUploadFails() throws IOException {
        ContractPdfRequest request = buildValidContractRequest();
        File signedPdf = createTempPdf();

        when(azureBlobClient.getFileAsText(CONTRACT_TEMPLATE_PATH)).thenReturn("<html><body>Contract</body></html>");
        when(signatureService.signDocument(any(File.class), eq(INSTITUTION_DESCRIPTION), eq(PRODUCT_ID)))
                .thenReturn(Uni.createFrom().item(signedPdf));
        doThrow(new SelfcareAzureStorageException("Upload failed", "500"))
                .when(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));

        var awaiter = documentContentService.createContractPdf(request).await();
        assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
    }

    // ============================================
    // createAttachmentPdf - Success scenarios
    // ============================================

    @Test
    void createAttachmentPdf_shouldReturnSuccess_whenValidRequestWithHtmlTemplate() {
        AttachmentPdfRequest request = buildValidAttachmentRequest();

        when(azureBlobClient.getFileAsText(ATTACHMENT_TEMPLATE_PATH)).thenReturn("<html><body>Attachment</body></html>");

        CreatePdfResponse response = documentContentService.createAttachmentPdf(request)
                .await().indefinitely();

        assertNotNull(response);
        assertNotNull(response.getStoragePath());
        assertNotNull(response.getFilename());
        assertTrue(response.getFilename().contains(ATTACHMENT_NAME));
        assertTrue(response.getStoragePath().contains("/attachments"));
        verify(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));
    }

    @Test
    void createAttachmentPdf_shouldReturnSuccess_whenValidRequestWithPdfTemplate() throws IOException {
        AttachmentPdfRequest request = buildValidAttachmentRequest();
        request.setAttachmentTemplatePath("templates/attachment.pdf");
        File pdfTemplate = createTempPdf();

        when(azureBlobClient.getFileAsPdf("templates/attachment.pdf")).thenReturn(pdfTemplate);

        CreatePdfResponse response = documentContentService.createAttachmentPdf(request)
                .await().indefinitely();

        assertNotNull(response);
        assertNotNull(response.getStoragePath());
        verify(azureBlobClient).getFileAsPdf("templates/attachment.pdf");
    }

    @Test
    void createAttachmentPdf_shouldReturnSuccess_withGpuData() {
        AttachmentPdfRequest request = buildValidAttachmentRequest();
        request.getInstitution().setGpuData(GpuDataPdfData.builder()
                .businessRegisterNumber("BR123")
                .legalRegisterNumber("LR456")
                .legalRegisterName("Legal Register")
                .build());

        when(azureBlobClient.getFileAsText(ATTACHMENT_TEMPLATE_PATH)).thenReturn("<html><body>Attachment</body></html>");

        CreatePdfResponse response = documentContentService.createAttachmentPdf(request)
                .await().indefinitely();

        assertNotNull(response);
    }

    @Test
    void createAttachmentPdf_shouldReturnSuccess_withProductNameContainingSpaces() {
        AttachmentPdfRequest request = buildValidAttachmentRequest();
        request.setProductName("Product With Spaces");

        when(azureBlobClient.getFileAsText(ATTACHMENT_TEMPLATE_PATH)).thenReturn("<html><body>Attachment</body></html>");

        CreatePdfResponse response = documentContentService.createAttachmentPdf(request)
                .await().indefinitely();

        assertNotNull(response);
        assertTrue(response.getFilename().contains("Product_With_Spaces"));
    }

    // ============================================
    // createAttachmentPdf - Error scenarios
    // ============================================

    @Test
    void createAttachmentPdf_shouldThrowInternalException_whenTemplateLoadFails() {
        AttachmentPdfRequest request = buildValidAttachmentRequest();

        when(azureBlobClient.getFileAsText(ATTACHMENT_TEMPLATE_PATH))
                .thenThrow(new SelfcareAzureStorageException("Template not found", "404"));

        var awaiter = documentContentService.createAttachmentPdf(request).await();
        assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
    }

    @Test
    void createAttachmentPdf_shouldThrowException_whenUploadFails() {
        AttachmentPdfRequest request = buildValidAttachmentRequest();

        when(azureBlobClient.getFileAsText(ATTACHMENT_TEMPLATE_PATH)).thenReturn("<html><body>Attachment</body></html>");
        doThrow(new SelfcareAzureStorageException("Upload failed", "500"))
                .when(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));

        var awaiter = documentContentService.createAttachmentPdf(request).await();
        assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
    }

    // ============================================
    // deleteContract
    // ============================================

    @Test
    void deleteContract_shouldDeleteFilesAndReturnSuccessMessage() {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));

        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        List<File> generatedFiles = new ArrayList<>();
        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(invocation -> {
            File newTempFile = createTempPdf(); // Il tuo metodo helper
            generatedFiles.add(newTempFile);
            return newTempFile;
        });

        when(documentService.updateDocumentContractFiles(any(Document.class)))
                .thenReturn(Uni.createFrom().item(1L));

        // Act
        String result = documentContentService.deleteContract(onboardingId)
                .await().indefinitely();

        // Assert
        assertNotNull(result);
        assertEquals("Contract deleted successfully", result);

        verify(azureBlobClient, times(2)).retrieveFile(anyString());
        verify(azureBlobClient, times(2)).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, times(2)).removeFile(anyString());
        verify(documentService).updateDocumentContractFiles(doc);
        verify(telemetryService).trackContractDeleted(onboardingId);
        verify(telemetryService, never()).trackContractDeleteFailed(anyString(), anyString());
        for (File f : generatedFiles) {
            assertFalse(f.exists(), "temporary file " + f.getName() + "should have been removed from the finally block!");
        }
    }

    @Test
    void deleteContract_shouldRecoverGracefully_whenAzureThrowsIOException() throws IOException {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf");
        doc.setContractFilename("contract.pdf");

        File phantomFile = Files.createTempFile("phantom", ".pdf").toFile();
        phantomFile.delete();

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        when(azureBlobClient.retrieveFile(anyString())).thenReturn(phantomFile);

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("Contract deletion skipped due to error", result);
        verify(documentService, never()).updateDocumentContractFiles(any());
        verify(telemetryService).trackContractDeleteFailed(eq(onboardingId), anyString());
        verify(telemetryService, never()).trackContractDeleted(anyString());
    }

    @Test
    void deleteContract_shouldSucceed_whenUnsignedContractNotFoundOnAzure() throws IOException {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf.p7m");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        // Signed contract retrieveFile succeeds, unsigned contract retrieveFile throws
        File tempSignedFile = createTempPdf();
        when(azureBlobClient.retrieveFile(eq("contracts/test-onboarding-123/signed_contract.pdf.p7m")))
                .thenReturn(tempSignedFile);
        when(azureBlobClient.retrieveFile(eq("/contracts/test-onboarding-123/contract.pdf")))
                .thenThrow(new RuntimeException("BlobNotFound: The specified blob does not exist."));

        when(documentService.updateDocumentContractFiles(any(Document.class)))
                .thenReturn(Uni.createFrom().item(1L));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("Contract deleted successfully", result);
        // Signed contract was moved to deleted path
        verify(azureBlobClient).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient).removeFile(eq("contracts/test-onboarding-123/signed_contract.pdf.p7m"));
        // Unsigned contract was NOT deleted (it didn't exist)
        verify(azureBlobClient, never()).removeFile(eq("/contracts/test-onboarding-123/contract.pdf"));
        // DB was updated and contractFilename kept original value
        verify(documentService).updateDocumentContractFiles(argThat(d ->
                "contract.pdf".equals(d.getContractFilename())
        ));
        verify(telemetryService).trackContractDeleted(onboardingId);
        verify(telemetryService, never()).trackContractDeleteFailed(anyString(), anyString());
    }

    @Test
    void deleteContract_shouldRecoverGracefully_whenSignedContractNotFoundOnAzure() {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf.p7m");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        // Signed contract retrieveFile throws
        when(azureBlobClient.retrieveFile(eq("contracts/test-onboarding-123/signed_contract.pdf.p7m")))
                .thenThrow(new RuntimeException("BlobNotFound: The specified blob does not exist."));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("Contract deletion skipped due to error", result);
        // No file should have been moved or deleted
        verify(azureBlobClient, never()).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, never()).removeFile(anyString());
        verify(documentService, never()).updateDocumentContractFiles(any());
        verify(telemetryService).trackContractDeleteFailed(eq(onboardingId), anyString());
        verify(telemetryService, never()).trackContractDeleted(anyString());
    }

    @Test
    void deleteContract_shouldRecoverGracefully_whenDocumentNotFoundInDB() {
        // Arrange
        String onboardingId = "invalid-onboarding-id";

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().failure(new ResourceNotFoundException("Document not found")));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        assertEquals("Contract deletion skipped due to error", result);
        verify(azureBlobClient, never()).retrieveFile(anyString());
        verify(telemetryService).trackContractDeleteFailed(eq(onboardingId), anyString());
        verify(telemetryService, never()).trackContractDeleted(anyString());
    }

    @Test
    void deleteContract_shouldSkip_whenContractSignedIsNull() {
        // Arrange
        String onboardingId = "test-onboarding-no-contract";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned(null);
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("No contract to delete", result);
        verify(azureBlobClient, never()).retrieveFile(anyString());
        verify(documentService, never()).updateDocumentContractFiles(any());
        verify(telemetryService, never()).trackContractDeleted(anyString());
        verify(telemetryService, never()).trackContractDeleteFailed(anyString(), anyString());
    }

    @Test
    void deleteContract_shouldSkip_whenContractSignedIsBlank() {
        // Arrange
        String onboardingId = "test-onboarding-blank-contract";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("   ");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("No contract to delete", result);
        verify(azureBlobClient, never()).retrieveFile(anyString());
        verify(documentService, never()).updateDocumentContractFiles(any());
        verify(telemetryService, never()).trackContractDeleted(anyString());
        verify(telemetryService, never()).trackContractDeleteFailed(anyString(), anyString());
    }

    @Test
    void deleteContract_shouldSucceedAfterRetries_andNotTriggerRollback() {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        List<File> generatedFiles = new ArrayList<>();
        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(invocation -> {
            File newTempFile = createTempPdf();
            generatedFiles.add(newTempFile);
            return newTempFile;
        });

        AtomicInteger attemptCounter = new AtomicInteger(0);
        when(documentService.updateDocumentContractFiles(any(Document.class)))
                .thenReturn(Uni.createFrom().deferred(() -> {
                    int attempt = attemptCounter.incrementAndGet();
                    if (attempt <= 2) {
                        return Uni.createFrom().failure(new RuntimeException("Temporary DB Error (Attempt " + attempt + ")"));
                    }
                    return Uni.createFrom().item(1L);
                }));

        // Act
        String result = documentContentService.deleteContract(onboardingId)
                .await().indefinitely();

        // Assert
        assertEquals("Contract deleted successfully", result);

        assertEquals(3, attemptCounter.get());

        verify(azureBlobClient, times(2)).retrieveFile(anyString());
        verify(azureBlobClient, times(2)).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, times(2)).removeFile(anyString());
    }

    @Test
    void deleteContract_shouldTriggerAzureRollback_whenDbFailsConsistently() {
        // Arrange
        String onboardingId = "test-onboarding-123";
        Document doc = buildDocument();
        doc.setOnboardingId(onboardingId);
        doc.setContractSigned("contracts/test-onboarding-123/signed_contract.pdf");
        doc.setContractFilename("contract.pdf");

        when(documentService.getDocumentByOnboardingId(onboardingId))
                .thenReturn(Uni.createFrom().item(doc));
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(documentMsConfig.getDeletePath()).thenReturn("/deleted/");

        List<File> generatedFiles = new ArrayList<>();
        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(invocation -> {
            File newTempFile = createTempPdf();
            generatedFiles.add(newTempFile);
            return newTempFile;
        });

        when(documentService.updateDocumentContractFiles(any(Document.class)))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("Fatal DB Error")));

        // Act
        String result = documentContentService.deleteContract(onboardingId).await().indefinitely();

        // Assert
        assertEquals("Contract deletion skipped due to error", result);
        verify(telemetryService).trackContractDeleteFailed(eq(onboardingId), anyString());
        verify(telemetryService, never()).trackContractDeleted(anyString());

        verify(azureBlobClient, times(4)).retrieveFile(anyString());
        verify(azureBlobClient, times(4)).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, times(4)).removeFile(anyString());

        assertEquals(4, generatedFiles.size());
        for (File f : generatedFiles) {
            assertFalse(f.exists(), "Memory leak: un file del rollback non è stato eliminato!");
        }
    }

    // ============================================
    // uploadSignedContract
    // ============================================

    @Test
    void uploadSignedContract_shouldCompleteSuccessfully() {
        // Arrange
        String fileName = "contract.p7m";
        List<String> fiscalCodes = List.of("FC123");
        boolean skipVerification = false;
        boolean skipSignerIdentityCheck = false;

        byte[] cms = {0x30, 0x03, 0x06, 0x01, 0x2a};
        String encodedCms = Base64.getEncoder().encodeToString(cms);
        InputStream dummyFile = new ByteArrayInputStream(
                (encodedCms.substring(0, 4) + "\r\n" + encodedCms.substring(4)).getBytes(StandardCharsets.US_ASCII));

        Document mockDocument = buildDocument(); // Usa il tuo helper esistente
        mockDocument.setContractFilename("original_contract.pdf");

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), isNull()))
                .thenReturn(Uni.createFrom().item(mockDocument));
        when(signatureService.verifyContractSignature(eq(ONBOARDING_ID), any(File.class), eq(fiscalCodes), eq(skipVerification), eq(skipSignerIdentityCheck)))
                .thenAnswer(invocation -> {
                    File uploadedFile = invocation.getArgument(1);
                    assertArrayEquals(cms, Files.readAllBytes(uploadedFile.toPath()));
                    return Uni.createFrom().voidItem();
                });
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");
        when(azureBlobClient.uploadFile(anyString(), anyString(), any(byte[].class)))
                .thenAnswer(invocation -> {
                    assertArrayEquals(cms, invocation.getArgument(2));
                    return "/contracts/" + ONBOARDING_ID + "/signed_original_contract.pdf";
                });
        when(documentService.updateDocumentContractFilesById(any(Document.class)))
                .thenReturn(Uni.createFrom().item(1L));

        // Act
        DocumentBuilderRequest request = new DocumentBuilderRequest();
        request.setFiscalCodes(fiscalCodes);
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, request, false, dummyFile, fileName, false, 1).await();

        // Assert
        assertDoesNotThrow(awaiter::indefinitely);
        verify(signatureService).verifyContractSignature(
                eq(ONBOARDING_ID), any(File.class), eq(fiscalCodes), eq(skipVerification), eq(skipSignerIdentityCheck));
        verify(azureBlobClient).uploadFile(eq("/contracts/" + ONBOARDING_ID), anyString(), any(byte[].class));
        verify(documentService).updateDocumentContractFilesById(any(Document.class));
    }

    @Test
    void uploadSignedContract_shouldThrowException_whenSignatureVerificationFails() {
        // Arrange
        InputStream mockFile = new ByteArrayInputStream("dummy content".getBytes());
        String fileName = "filename";

        Document mockDocument = buildDocument();

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), isNull()))
                .thenReturn(Uni.createFrom().item(mockDocument));

        // Simuliamo il fallimento della firma
        when(signatureService.verifyContractSignature(anyString(), any(File.class), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Uni.createFrom().failure(new InvalidRequestException("Invalid Signature", "400")));

        // Act
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, new DocumentBuilderRequest(), false, mockFile, fileName,false, 1).await();

        // Assert
        InvalidRequestException ex = assertThrows(InvalidRequestException.class, awaiter::indefinitely);
        assertEquals("Invalid Signature", ex.getMessage());

        // Azure e DB non devono essere mai chiamati
        verify(azureBlobClient, never()).uploadFile(anyString(), anyString(), any(byte[].class));
        verify(documentService, never()).updateDocumentContractFilesById(any());
    }

    @Test
    void uploadSignedContract_shouldRollbackNewDocument_whenSignatureVerificationFails_andDocumentCreatedInCall() {
        // Arrange
        InputStream mockFile = new ByteArrayInputStream("dummy content".getBytes());
        String fileName = "filename";

        // No previous document in DB
        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().nullItem());

        // handleContractDocument creates a new document for this call
        Document newDoc = buildDocument();
        newDoc.setId("new-doc-id");
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), isNull()))
                .thenReturn(Uni.createFrom().item(newDoc));

        // signature verification fails
        when(signatureService.verifyContractSignature(anyString(), any(File.class), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Uni.createFrom().failure(new InvalidRequestException("Invalid Signature", "400")));

        // deleteDocumentById will be invoked as part of rollback - mock success
        when(documentService.deleteDocumentById("new-doc-id"))
                .thenReturn(Uni.createFrom().item(true));

        // Act
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, new DocumentBuilderRequest(), false, mockFile, fileName, false, 1).await();

        // Assert
        InvalidRequestException ex = assertThrows(InvalidRequestException.class, awaiter::indefinitely);
        assertEquals("Invalid Signature", ex.getMessage());

        // Rollback: the newly created document must be deleted
        verify(documentService).deleteDocumentById("new-doc-id");
        // Azure and DB update must not be called
        verify(azureBlobClient, never()).uploadFile(anyString(), anyString(), any(byte[].class));
        verify(documentService, never()).updateDocumentContractFilesById(any());
    }

    @Test
    void uploadSignedContract_shouldNotRollbackWhenReusingExistingDocument_onSignatureFailure() {
        // Arrange
        InputStream mockFile = new ByteArrayInputStream("dummy content".getBytes());
        String fileName = "filename";

        // There is a previous document in DB
        Document existingDoc = buildDocument();
        existingDoc.setId("existing-id");
        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(existingDoc));

        // handleContractDocument returns the same existing document (reuse)
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), any(Document.class)))
                .thenReturn(Uni.createFrom().item(existingDoc));

        // signature verification fails
        when(signatureService.verifyContractSignature(anyString(), any(File.class), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Uni.createFrom().failure(new InvalidRequestException("Invalid Signature", "400")));

        // Act
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, new DocumentBuilderRequest(), false, mockFile, fileName,false, 1).await();

        // Assert
        InvalidRequestException ex = assertThrows(InvalidRequestException.class, awaiter::indefinitely);
        assertEquals("Invalid Signature", ex.getMessage());

        // Since the document was reused (not newly created), rollback should NOT delete it
        verify(documentService, never()).deleteDocumentById(anyString());
        verify(azureBlobClient, never()).uploadFile(anyString(), anyString(), any(byte[].class));
        verify(documentService, never()).updateDocumentContractFilesById(any());
    }

    @Test
    void uploadSignedContract_shouldThrowException_whenAzureUploadFails() {
        // Arrange
        InputStream mockFile = new ByteArrayInputStream("dummy content".getBytes());
        String fileName = "filename";

        Document mockDocument = buildDocument();

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), isNull()))
                .thenReturn(Uni.createFrom().item(mockDocument));
        when(signatureService.verifyContractSignature(anyString(), any(File.class), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Uni.createFrom().voidItem());
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");

        // Simuliamo il fallimento di Azure usando l'eccezione custom di Selfcare!
        doThrow(new SelfcareAzureStorageException("Azure timeout", "500"))
                .when(azureBlobClient).uploadFile(anyString(), anyString(), any(byte[].class));

        // Act
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, new DocumentBuilderRequest(), false, mockFile, fileName, false, 1).await();

        // Assert
        SelfcareAzureStorageException ex = assertThrows(SelfcareAzureStorageException.class, awaiter::indefinitely);
        // Ora cerchiamo il messaggio corretto lanciato dalla nostra eccezione
        assertTrue(ex.getMessage().contains("Azure timeout"));

        // Il DB non deve essere toccato
        verify(documentService, never()).updateDocumentContractFilesById(any());
    }

    @Test
    void uploadSignedContract_shouldTriggerRollback_whenDbUpdateFails() {
        // Arrange
        String uploadedPath = "/contracts/" + ONBOARDING_ID + "/signed_file.pdf";
        String fileName = "filename";
        InputStream mockFile = new ByteArrayInputStream("dummy content".getBytes());
        Document mockDocument = buildDocument();

        when(documentRepository.findByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().nullItem());
        when(documentService.handleContractDocument(any(DocumentBuilderRequest.class), isNull()))
                .thenReturn(Uni.createFrom().item(mockDocument));
        when(signatureService.verifyContractSignature(anyString(), any(File.class), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Uni.createFrom().voidItem());
        when(documentMsConfig.getContractPath()).thenReturn("/contracts/");

        // Azure ha successo
        when(azureBlobClient.uploadFile(anyString(), anyString(), any(byte[].class)))
                .thenReturn(uploadedPath);

        // Il DB fallisce!
        when(documentService.updateDocumentContractFilesById(any(Document.class)))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("Mongo DB is down")));

        // Act
        var awaiter = documentContentService.uploadSignedContract(
                ONBOARDING_ID, new DocumentBuilderRequest(), false, mockFile, fileName,false, 1).await();

        // Assert
        RuntimeException ex = assertThrows(RuntimeException.class, awaiter::indefinitely);
        assertEquals("Mongo DB is down", ex.getMessage());

        // VERIFICA SAGA: Azure deve essere stato chiamato per rimuovere il file appena caricato!
        verify(azureBlobClient).removeFile(uploadedPath);
    }

    // ============================================
    // Helper methods for building test objects
    // ============================================

    private ContractPdfRequest buildValidContractRequest() {
        return ContractPdfRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .contractTemplatePath(CONTRACT_TEMPLATE_PATH)
                .productId(PRODUCT_ID)
                .productName(PRODUCT_NAME)
                .institution(buildValidInstitutionPdfData())
                .manager(buildValidUserPdfData("manager-1", "MNGTAX001"))
                .build();
    }

    private AttachmentPdfRequest buildValidAttachmentRequest() {
        return AttachmentPdfRequest.builder()
                .onboardingId(ONBOARDING_ID)
                .attachmentTemplatePath(ATTACHMENT_TEMPLATE_PATH)
                .productId(PRODUCT_ID)
                .productName(PRODUCT_NAME)
                .attachmentName(ATTACHMENT_NAME)
                .institution(buildValidInstitutionPdfData())
                .manager(buildValidUserPdfData("manager-1", "MNGTAX001"))
                .build();
    }

    private InstitutionPdfData buildValidInstitutionPdfData() {
        return InstitutionPdfData.builder()
                .id("inst-123")
                .taxCode("12345678901")
                .description(INSTITUTION_DESCRIPTION)
                .digitalAddress("pec@test.it")
                .address("Via Test 123")
                .zipCode("00100")
                .city("Roma")
                .county("RM")
                .country("Italia")
                .build();
    }

    private UserPdfData buildValidUserPdfData(String id, String taxCode) {
        return UserPdfData.builder()
                .id(id)
                .taxCode(taxCode)
                .name("Mario")
                .surname("Rossi")
                .email("mario.rossi@test.it")
                .role(PartyRole.MANAGER)
                .build();
    }

    private PaymentServiceProviderPdfData buildPaymentServiceProviderData() {
        return PaymentServiceProviderPdfData.builder()
                .abiCode("12345")
                .businessRegisterNumber("BR123")
                .legalRegisterNumber("LR456")
                .legalRegisterName("Register Name")
                .vatNumberGroup(false)
                .build();
    }

    // ============================================
    // deleteUserAttachments
    // ============================================


    private Document buildUserAttachment(String id, String attachmentPath, String attachmentName) {
        Document doc = new Document();
        doc.setId(id);
        doc.setOnboardingId(ONBOARDING_ID);
        doc.setRootOnboardingId(ONBOARDING_ID);
        doc.setProductId("prod-io");
        doc.setType(DocumentType.ATTACHMENT);
        doc.setStorageOrigin(StorageOrigin.USER);
        doc.setAttachmentName(attachmentName);
        doc.setAttachmentPath(attachmentPath);
        return doc;
    }

    @Test
    void deleteUserAttachments_shouldReturnNoop_whenNoAttachmentsFound() {
        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(List.<Document>of()));

        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        assertEquals("No user attachments to delete", result);
        verify(azureBlobClient, never()).retrieveFile(anyString());
        verify(documentRepository, never()).updateAttachmentPathById(anyString(), anyString());
        verify(telemetryService, never()).trackUserAttachmentsDeleted(anyString(), anyList());
        verify(telemetryService, never()).trackUserAttachmentsDeleteFailed(anyString(), anyString());
    }

    @Test
    void deleteUserAttachments_shouldMoveEveryAttachment_andUpdateAttachmentPath() {
        Document a1 = buildUserAttachment("doc-1", "parties/docs/" + ONBOARDING_ID + "/attachments/a1.pdf", "a1.pdf");
        Document a2 = buildUserAttachment("doc-2", "parties/docs/" + ONBOARDING_ID + "/attachments/a2.pdf", "a2.pdf");

        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentMsConfig.getDeletePath()).thenReturn("parties/deleted/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(List.of(a1, a2)));

        List<File> generatedFiles = new ArrayList<>();
        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(inv -> {
            File tmp = createTempPdf();
            generatedFiles.add(tmp);
            return tmp;
        });
        when(documentRepository.updateAttachmentPathById(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(1L));

        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        assertEquals("User attachments deleted successfully: 2/2 [a1.pdf, a2.pdf]", result);

        verify(azureBlobClient, times(2)).retrieveFile(anyString());
        verify(azureBlobClient, times(2)).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, times(2)).removeFile(anyString());

        verify(documentRepository).updateAttachmentPathById("doc-1",
                "parties/deleted/" + ONBOARDING_ID + "/attachments/a1.pdf");
        verify(documentRepository).updateAttachmentPathById("doc-2",
                "parties/deleted/" + ONBOARDING_ID + "/attachments/a2.pdf");

        // In-memory entity state kept coherent with the new path.
        assertEquals("parties/deleted/" + ONBOARDING_ID + "/attachments/a1.pdf", a1.getAttachmentPath());
        assertEquals("parties/deleted/" + ONBOARDING_ID + "/attachments/a2.pdf", a2.getAttachmentPath());

        verify(telemetryService).trackUserAttachmentsDeleted(ONBOARDING_ID, List.of("a1.pdf", "a2.pdf"));
        verify(telemetryService, never()).trackUserAttachmentsDeleteFailed(anyString(), anyString());

        for (File f : generatedFiles) {
            assertFalse(f.exists(), "temporary file " + f.getName() + " should have been removed by the finally block");
        }
    }

    @Test
    void deleteUserAttachments_shouldSkipItem_whenAttachmentPathIsBlank() {
        Document a1 = buildUserAttachment("doc-1", " ", "blank.pdf"); // blank
        Document a2 = buildUserAttachment("doc-2", "parties/docs/" + ONBOARDING_ID + "/attachments/a2.pdf", "a2.pdf");

        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentMsConfig.getDeletePath()).thenReturn("parties/deleted/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(List.of(a1, a2)));

        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(inv -> createTempPdf());
        when(documentRepository.updateAttachmentPathById(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(1L));

        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        assertEquals("User attachments deleted successfully: 1/2 [a2.pdf]", result);
        verify(azureBlobClient, times(1)).retrieveFile(anyString());
        verify(documentRepository, times(1)).updateAttachmentPathById(anyString(), anyString());
        verify(telemetryService).trackUserAttachmentsDeleted(ONBOARDING_ID, List.of("a2.pdf"));
    }

    @Test
    void deleteUserAttachments_shouldSkipItem_whenAzureBlobNotFound() {
        Document a1 = buildUserAttachment("doc-1", "parties/docs/" + ONBOARDING_ID + "/attachments/missing.pdf", "missing.pdf");
        Document a2 = buildUserAttachment("doc-2", "parties/docs/" + ONBOARDING_ID + "/attachments/present.pdf", "present.pdf");

        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentMsConfig.getDeletePath()).thenReturn("parties/deleted/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(List.of(a1, a2)));

        when(azureBlobClient.retrieveFile(a1.getAttachmentPath()))
                .thenThrow(new SelfcareAzureStorageException("blob not found", "404"));
        when(azureBlobClient.retrieveFile(a2.getAttachmentPath()))
                .thenAnswer(inv -> createTempPdf());
        when(documentRepository.updateAttachmentPathById(anyString(), anyString()))
                .thenReturn(Uni.createFrom().item(1L));

        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        assertEquals("User attachments deleted successfully: 1/2 [present.pdf]", result);
        verify(documentRepository, times(1)).updateAttachmentPathById(eq("doc-2"), anyString());
        verify(documentRepository, never()).updateAttachmentPathById(eq("doc-1"), anyString());
        verify(telemetryService).trackUserAttachmentsDeleted(ONBOARDING_ID, List.of("present.pdf"));
    }

    @Test
    void deleteUserAttachments_shouldRollbackAzureMove_whenDbUpdateFailsConsistently() {
        // Arrange: one user attachment, Azure move succeeds, Mongo update keeps failing → rollback is triggered.
        Document a1 = buildUserAttachment("doc-1",
                "parties/docs/" + ONBOARDING_ID + "/attachments/a1.pdf", "a1.pdf");

        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentMsConfig.getDeletePath()).thenReturn("parties/deleted/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().item(List.of(a1)));

        List<File> generatedFiles = new ArrayList<>();
        when(azureBlobClient.retrieveFile(anyString())).thenAnswer(inv -> {
            File tmp = createTempPdf();
            generatedFiles.add(tmp);
            return tmp;
        });

        // Persistent DB failure to exhaust the retry policy and trigger the rollback path.
        when(documentRepository.updateAttachmentPathById(eq("doc-1"), anyString()))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("Fatal DB Error")));

        // Act
        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        // Assert: outer flow recovers gracefully, failure is tracked, success telemetry is not emitted.
        assertEquals("User attachments deletion skipped due to error", result);
        verify(telemetryService).trackUserAttachmentsDeleteFailed(eq(ONBOARDING_ID), anyString());
        verify(telemetryService, never()).trackUserAttachmentsDeleted(anyString(), anyList());

        // Rollback contract: 1 initial move + 1 rollback move → 2 retrieve / upload / remove interactions on Azure.
        verify(azureBlobClient, times(2)).retrieveFile(anyString());
        verify(azureBlobClient, times(2)).uploadFilePath(anyString(), any(byte[].class));
        verify(azureBlobClient, times(2)).removeFile(anyString());

        // Rollback re-uploads back to the original path and removes the moved (deleted-path) blob.
        verify(azureBlobClient).uploadFilePath(
                eq("parties/docs/" + ONBOARDING_ID + "/attachments/a1.pdf"), any(byte[].class));
        verify(azureBlobClient).removeFile(
                eq("parties/deleted/" + ONBOARDING_ID + "/attachments/a1.pdf"));

        // No temp files must be left behind by the rollback helper.
        for (File f : generatedFiles) {
            assertFalse(f.exists(),
                    "temporary file " + f.getName() + " should have been removed by the rollback path");
        }
    }

    @Test
    void deleteUserAttachments_shouldRecoverGracefully_whenRepositoryFails() {
        when(documentMsConfig.getContractPath()).thenReturn("parties/docs/");
        when(documentRepository.findUserAttachmentsByOnboardingId(ONBOARDING_ID))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("db down")));

        String result = documentContentService.deleteUserAttachments(ONBOARDING_ID)
                .await().indefinitely();

        assertEquals("User attachments deletion skipped due to error", result);
        verify(telemetryService).trackUserAttachmentsDeleteFailed(eq(ONBOARDING_ID), anyString());
        verify(telemetryService, never()).trackUserAttachmentsDeleted(anyString(), anyList());
    }
}
