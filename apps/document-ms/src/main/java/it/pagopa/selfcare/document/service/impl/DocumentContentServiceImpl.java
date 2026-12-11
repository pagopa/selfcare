package it.pagopa.selfcare.document.service.impl;

import eu.europa.esig.dss.model.DSSDocument;
import eu.europa.esig.dss.model.FileDocument;
import eu.europa.esig.dss.validation.SignedDocumentValidator;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import it.pagopa.selfcare.azurestorage.AzureBlobClient;
import it.pagopa.selfcare.document.config.DocumentMsConfig;
import it.pagopa.selfcare.document.exception.InternalException;
import it.pagopa.selfcare.document.exception.InvalidRequestException;
import it.pagopa.selfcare.document.exception.ResourceNotFoundException;
import it.pagopa.selfcare.document.exception.UpdateNotAllowedException;
import it.pagopa.selfcare.document.model.FormItem;
import it.pagopa.selfcare.document.model.dto.request.*;
import it.pagopa.selfcare.document.model.dto.response.CreatePdfResponse;
import it.pagopa.selfcare.document.model.entity.Document;
import it.pagopa.selfcare.document.model.StorageOrigin;
import it.pagopa.selfcare.document.repository.DocumentRepository;
import it.pagopa.selfcare.document.service.DocumentContentService;
import it.pagopa.selfcare.document.service.DocumentMsTelemetryService;
import it.pagopa.selfcare.document.service.DocumentService;
import it.pagopa.selfcare.document.service.PdfGenerationService;
import it.pagopa.selfcare.document.service.SignatureService;
import it.pagopa.selfcare.document.storage.TemplateStorage;
import it.pagopa.selfcare.document.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.document.util.DocumentFileUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.RestResponse;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

import static it.pagopa.selfcare.document.config.DocumentMsConfig.PDF_FORMAT_FILENAME;
import static it.pagopa.selfcare.document.util.ErrorMessage.ATTACHMENT_UPLOAD_ERROR;
import static it.pagopa.selfcare.document.util.ErrorMessage.GENERIC_ERROR;
import static it.pagopa.selfcare.document.util.ErrorMessage.INSTITUTION_DESCRIPTION_REQUIRED;
import static it.pagopa.selfcare.document.util.LogSanitizer.sanitize;
import static it.pagopa.selfcare.document.util.Utils.*;
import static it.pagopa.selfcare.onboarding.common.DocumentType.ATTACHMENT;

/**
 * Implementation of DocumentContentService for creating, retrieving, and managing PDF documents.
 * Integrates with Azure Blob Storage for persistence and DSS for digital signatures.
 * Includes architectural resilience patterns (Retries with backoff and Compensating Transactions/Rollbacks).
 */
@Slf4j
@ApplicationScoped
public class DocumentContentServiceImpl implements DocumentContentService {
    public static final String HTTP_HEADER_VALUE_ATTACHMENT_FILENAME = "attachment;filename=";
    private static final String FILE_NAME_AGGREGATES_CSV = "aggregates.csv";
    private static final String PATH_SEPARATOR = "/";

    private final DocumentMsConfig documentMsConfig;
    private final SignatureService signatureService;
    private final DocumentRepository documentRepository;
    private final DocumentService documentService;
    private final PdfGenerationService pdfGenerationService;
    private final DocumentMsTelemetryService telemetryService;
    private final TenantBlobClientProvider blobClientProvider;
    private final TemplateStorage templateStorage;

    @ConfigProperty(name = "document-ms.blob-storage.path-contracts")
    String pathContracts;

    @ConfigProperty(name = "document-ms.retry.min-backoff-ms", defaultValue = "500")
    long retryMinBackoff;

    @ConfigProperty(name = "document-ms.retry.max-backoff-ms", defaultValue = "2000")
    long retryMaxBackoff;

    @ConfigProperty(name = "document-ms.retry.max-attempts", defaultValue = "3")
    int retryMaxAttempts;

    @Inject
    public DocumentContentServiceImpl(
            DocumentMsConfig documentMsConfig,
            SignatureService signatureService,
            DocumentRepository documentRepository,
            DocumentService documentService,
            PdfGenerationService pdfGenerationService,
            DocumentMsTelemetryService telemetryService,
            TenantBlobClientProvider blobClientProvider,
            TemplateStorage templateStorage) {
        this.documentMsConfig = documentMsConfig;
        this.signatureService = signatureService;
        this.documentRepository = documentRepository;
        this.documentService = documentService;
        this.pdfGenerationService = pdfGenerationService;
        this.telemetryService = telemetryService;
        this.blobClientProvider = blobClientProvider;
        this.templateStorage = templateStorage;
    }

    @Override
    public Uni<CreatePdfResponse> createContractPdf(ContractPdfRequest request) {
        log.info("START - createContractPdf for template: {} with onboardingId: {}",
                sanitize(request.getContractTemplatePath()), sanitize(request.getOnboardingId()));
        if (StringUtils.isBlank(request.getInstitution().getDescription())) {
            log.warn("createContractPdf rejected - institution.description is blank for onboardingId: {}",
                    sanitize(request.getOnboardingId()));
            return Uni.createFrom().failure(new InvalidRequestException(
                    INSTITUTION_DESCRIPTION_REQUIRED.getMessage().formatted(sanitize(request.getOnboardingId())),
                    INSTITUTION_DESCRIPTION_REQUIRED.getCode()));
        }
        long start = System.currentTimeMillis();

        return buildContractContextAsync(request)
                .chain(ctx -> signPdfContextAsync(ctx, request))
                .chain(ctx -> uploadAndBuildResponse(ctx, "contract"))
                .invoke(response -> telemetryService.trackContractPdfCreated(
                        request.getOnboardingId(),
                        request.getProductId(),
                        System.currentTimeMillis() - start));
    }

    @Override
    public Uni<CreatePdfResponse> createAttachmentPdf(AttachmentPdfRequest request) {
        log.info("START - createAttachmentPdf for template: {} with onboardingId: {}",
                sanitize(request.getAttachmentTemplatePath()), sanitize(request.getOnboardingId()));
        long start = System.currentTimeMillis();

        return buildAttachmentContextAsync(request)
                .chain(ctx -> uploadAndBuildResponse(ctx, "attachment"))
                .invoke(response -> telemetryService.trackAttachmentPdfCreated(
                        request.getOnboardingId(),
                        request.getAttachmentName(),
                        System.currentTimeMillis() - start));
    }

    @Override
    public Uni<RestResponse<File>> retrieveSignedFile(String onboardingId, boolean downloadP7MFile) {
        return documentRepository.findCurrentSignedContract(onboardingId)
                .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(
                        String.format("Document with onboardingId %s not found", onboardingId)))
                .onItem().transformToUni(document ->
                        fetchFileFromBlob(document.getContractSigned(), document.getStorageOrigin())
                                .emitOn(Infrastructure.getDefaultWorkerPool())
                                .onItem().transformToUni(contract -> Uni.createFrom().item(() ->
                                                validateAndExtractSignedFile(contract, document.getContractSigned(), downloadP7MFile))
                                        .onFailure().transform(failure -> {
                                            log.error("Unable to process stored signed contract for onboardingId={}",
                                                    sanitize(onboardingId), failure);
                                            return new InternalException("Stored signed contract cannot be processed");
                                        }))
                                .onItem().transform(processedFile -> buildDownloadResponse(processedFile, document, true))
                );
    }

    private void isP7mValid(File contract) {
        signatureService.verifySignature(contract);
    }

    @Override
    public Uni<RestResponse<File>> retrieveContract(String onboardingId, boolean isSigned) {
    return documentRepository
        .findByOnboardingId(onboardingId)
        .onFailure()
        .retry()
        .withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff))
        .atMost(retryMaxAttempts)
        .onItem()
        .transformToUni(
            document ->
                fetchPdfFromAzureAsync(document, onboardingId, isSigned)
                    .onItem()
                    .transform(
                        contractFile -> buildDownloadResponse(contractFile, document, isSigned)));
    }

    @Override
    public Uni<RestResponse<File>> retrieveTemplateAttachment(String onboardingId, String templatePath,
                                                              String attachmentName, String institutionDescription,
                                                              String productId) {
        return Uni.createFrom()
                .item(() -> templateStorage.getFileAsPdf(templatePath))
                .runSubscriptionOn(Infrastructure.getDefaultExecutor())
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(String.format("Template Attachment not found on storage for onboarding: %s", onboardingId)))
                .chain(file -> signatureService.signDocument(file, institutionDescription, productId))
                .onItem().transform(file -> RestResponse.ResponseBuilder
                        .ok(file, MediaType.APPLICATION_OCTET_STREAM)
                        .header(HttpHeaders.CONTENT_DISPOSITION,
                                HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + attachmentName)
                        .build());
    }

    @Override
    public Uni<RestResponse<File>> retrieveAttachment(String onboardingId, String attachmentName) {
        return documentRepository.findAttachment(onboardingId, ATTACHMENT.name(), attachmentName)
                .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(String.format("Attachment with id %s not found", onboardingId)))
                .onItem().transformToUni(document ->
                        Uni.createFrom()
                                .item(() -> blobClientProvider.clientForCurrentTenant(document.getStorageOrigin())
                                        .getFileAsPdf(DocumentFileUtils.buildAttachmentPath(document, documentMsConfig.getContractPath())))
                                .runSubscriptionOn(Infrastructure.getDefaultExecutor())
                                .onItem().transform(contract -> RestResponse.ResponseBuilder
                                        .ok(contract, MediaType.APPLICATION_OCTET_STREAM)
                                        .header(
                                                HttpHeaders.CONTENT_DISPOSITION,
                                                HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + DocumentFileUtils.getAttachmentFileName(document)
                                        )
                                        .build())
                );
    }

    @Override
    public Uni<RestResponse<File>> retrieveRelatedDocument(String onboardingId, String documentId) {
        return documentRepository.findRelatedDocument(onboardingId, documentId)
                .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                .onItem().ifNull().failWith(() -> new ResourceNotFoundException(
                        String.format("Related document %s not found for onboarding %s", documentId, onboardingId)))
                .onItem().transformToUni(document -> {
                    String filePath = resolveRelatedDocumentPath(document);
                    return Uni.createFrom()
                            .item(() -> blobClientProvider.clientForCurrentTenant(document.getStorageOrigin()).getFileAsPdf(filePath))
                            .runSubscriptionOn(Infrastructure.getDefaultExecutor())
                            .onItem().transform(file -> RestResponse.ResponseBuilder
                                    .ok(file, MediaType.APPLICATION_OCTET_STREAM)
                                    .header(HttpHeaders.CONTENT_DISPOSITION,
                                            HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + new File(filePath).getName())
                                    .build());
                });
    }

    private String resolveRelatedDocumentPath(Document document) {
        if (ATTACHMENT.equals(document.getType())) {
            return DocumentFileUtils.buildAttachmentPath(document, documentMsConfig.getContractPath());
        }
        if (Objects.nonNull(document.getContractSigned()) && !document.getContractSigned().isBlank()) {
            return document.getContractSigned();
        }
        if (Objects.nonNull(document.getAttachmentPath()) && !document.getAttachmentPath().isBlank()) {
            return document.getAttachmentPath();
        }
        return DocumentFileUtils.getContractNotSigned(
                document.getOnboardingId(), documentMsConfig.getContractPath(), document.getContractFilename());
    }

    @Override
    public Uni<Void> uploadAttachment(DocumentBuilderRequest request, FormItem file) {
        log.info("Uploading attachment for onboardingId={}, productId={}, attachmentName={}",
                sanitize(request.getOnboardingId()),
                sanitize(request.getProductId()),
                sanitize(file.getFileName()));
        long start = System.currentTimeMillis();

        return verifyAttachmentDoesNotExist(request)
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .chain(() -> {
                    String uploadedDigest = performSecurityValidationsAndGetDigest(request, file);
                    boolean isP7M = DocumentFileUtils.isP7MFile(file.getFileName());
                    return persistAttachment(request, uploadedDigest, isP7M);
                })
                .call(document -> uploadToAzureReactive(document, file)
                        .onFailure().call(azureError -> {
                            log.error("Upload to Azure failed for attachment {}. Rolling back DB record...", sanitize(request.getAttachmentName()));
                            return documentRepository.deleteDocument(document.getId())
                                    .onFailure().invoke(e -> log.error("CRITICAL: Rollback failed for DB document {}", document.getId(), e));
                        })
                )
                .invoke(ignored -> telemetryService.trackAttachmentUploaded(
                        request.getOnboardingId(),
                        request.getProductId(),
                        request.getAttachmentName(),
                        System.currentTimeMillis() - start))
                .replaceWithVoid();
    }

    @Override
    public Uni<Void> uploadUserAttachment(UserAttachmentRequest request, FormItem file) {
        log.info("Uploading user attachment for onboardingId={}, productId={}, attachmentName={}, maxDocumentsRequired={}, originalFilename={}",
                sanitize(request.getOnboardingId()),
                sanitize(request.getProductId()),
                sanitize(request.getAttachmentName()),
                request.getMaxDocumentsRequired(),
                sanitize(file.getFileName()));
        long start = System.currentTimeMillis();

        return Uni.createFrom().voidItem()
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .invoke(() -> validateUserAttachmentPdf(file))
                .chain(() -> documentRepository.findAttachment(
                        request.getOnboardingId(), ATTACHMENT.name(), request.getAttachmentName()))
                .onItem().transformToUni(existing -> {
                    if (existing != null) {
                        log.info("Existing user attachment for onboardingId={}, attachmentName={}: overwriting in place",
                                sanitize(request.getOnboardingId()), sanitize(request.getAttachmentName()));
                        return overwriteExistingUserAttachment(existing, file);
                    }
                    if (allowsMultipleUploads(request.getMaxDocumentsRequired())) {
                        return insertIfCapacityAvailable(request, file);
                    }
                    return insertNewUserAttachment(request, file);
                })
                .invoke(ignored -> telemetryService.trackAttachmentUploaded(
                        request.getOnboardingId(),
                        request.getProductId(),
                        request.getAttachmentName(),
                        System.currentTimeMillis() - start))
                .replaceWithVoid();
    }

    private Uni<Void> insertIfCapacityAvailable(UserAttachmentRequest request, FormItem file) {
        return documentRepository.countUserAttachmentsByDocumentId(
                        request.getOnboardingId(), request.getAttachmentId())
                .onItem().transformToUni(existingCount -> {
                    int max = request.getMaxDocumentsRequired();
                    if (existingCount >= max) {
                        log.error("Max documents cap reached for onboardingId={}, attachmentName={}: existing={} max={}",
                                sanitize(request.getOnboardingId()),
                                sanitize(request.getAttachmentName()),
                                existingCount,
                                max);
                        return Uni.createFrom().failure(new UpdateNotAllowedException(
                                ATTACHMENT_UPLOAD_ERROR.getCode(),
                                String.format("Max documents cap (%d) reached for attachmentName %s",
                                        max, sanitize(request.getAttachmentName()))));
                    }
                    return insertNewUserAttachment(request, file);
                });
    }

    private Uni<Void> insertNewUserAttachment(UserAttachmentRequest request, FormItem file) {
        String attachmentName = request.getAttachmentName();
        return persistUserAttachment(request, attachmentName)
                .call(document -> uploadUserFileToAzureReactive(document, file, attachmentName)
                        .onFailure().call(azureError -> {
                            log.error("Upload to USER storage failed for attachmentName {}. Rolling back DB record...",
                                    sanitize(attachmentName));
                            return documentRepository.deleteDocument(document.getId())
                                    .onFailure().invoke(e -> log.error(
                                            "CRITICAL: Rollback failed for DB document {}", document.getId(), e));
                        }))
                .replaceWithVoid();
    }

    private Uni<Void> overwriteExistingUserAttachment(Document existing, FormItem file) {
        AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(existing.getStorageOrigin());
        String fullPath = existing.getAttachmentPath();
        return Uni.createFrom().item(file::getFile)
                .map(f -> {
                    try {
                        return azureBlobClient.uploadFilePath(fullPath, Files.readAllBytes(f.toPath()));
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure(java.io.UncheckedIOException.class)
                .transform(e -> new InternalException(GENERIC_ERROR.getCode(),
                        "Error overwriting user attachment for onboardingId " + existing.getOnboardingId()))
                .chain(overwrittenPath -> documentRepository.touchUpdatedAtById(existing.getId()))
                .replaceWithVoid();
    }

    private boolean allowsMultipleUploads(Integer maxDocumentsRequired) {
        return maxDocumentsRequired != null && maxDocumentsRequired > 1;
    }


    private void validateUserAttachmentPdf(FormItem file) {
        File fileToUpload = file.getFile();
        DocumentFileUtils.validateUploadedFile(fileToUpload);
        DocumentFileUtils.isPdfValid(fileToUpload);
    }


    private Uni<Document> persistUserAttachment(UserAttachmentRequest request, String attachmentName) {
        Document document = new Document();
        document.setId(UUID.randomUUID().toString());
        document.setOnboardingId(request.getOnboardingId());
        document.setProductId(request.getProductId());
        document.setType(ATTACHMENT);
        document.setAttachmentName(attachmentName);
        document.setCreatedAt(LocalDateTime.now());
        document.setUpdatedAt(LocalDateTime.now());
        document.setRootOnboardingId(request.getOnboardingId());
        document.setStorageOrigin(StorageOrigin.USER);
        Optional.ofNullable(request.getAttachmentDescription())
          .ifPresent(document::setAttachmentDescription);
        return documentRepository.persist(document).replaceWith(document);
    }

    private Uni<Void> uploadUserFileToAzureReactive(Document document, FormItem file, String storageFilename) {
        return Uni.createFrom().item(() -> uploadFileToAzure(
                        document.getStorageOrigin(),
                        storageFilename,
                        document.getOnboardingId(),
                        file.getFile()))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .chain(uploadedPath -> documentRepository.updateAttachmentPathById(document.getId(), uploadedPath)
                        .invoke(() -> document.setAttachmentPath(uploadedPath))
                        .onFailure().call(dbError -> {
                            log.error("DB attachmentPath update failed for documentId={}, uploadedPath={}. Rolling back Azure upload...",
                                    sanitize(document.getId()), sanitize(uploadedPath));
                            return rollbackAzureUpload(uploadedPath, blobClientProvider.clientForCurrentTenant(document.getStorageOrigin()));
                        })
                        .replaceWithVoid());
    }

    @Override
    public Uni<String> deleteContract(String onboardingId) {
        log.info("START - deleteContract for onboardingId: {}", sanitize(onboardingId));

        return documentService.getDocumentByOnboardingId(onboardingId)
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .chain(document -> {
                    if (Objects.isNull(document.getContractSigned()) || document.getContractSigned().isBlank()) {
                        log.info("No signed contract found for onboardingId: {}. Skipping deletion.", sanitize(onboardingId));
                        return Uni.createFrom().item("No contract to delete");
                    }

                    String basePath = documentMsConfig.getContractPath();
                    String originalSignedPath = DocumentFileUtils.buildAndValidateContractFilePath(document.getContractSigned(), basePath, true);
                    String originalContractPath = DocumentFileUtils.buildAndValidateContractFilePath(onboardingId + PATH_SEPARATOR + document.getContractFilename(), basePath, false);

                    String deletedSignedContract;
                    String deletedContractFile;

                    AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(document.getStorageOrigin());

                    try {
                        deletedSignedContract = deleteFileFromAzure(azureBlobClient, originalSignedPath, basePath);
                    } catch (Exception e) {
                        log.error("Error deleting signed contract from Azure for onboardingId {}: {}", sanitize(onboardingId), e.getMessage());
                        return Uni.createFrom().failure(new RuntimeException("Error deleting contract files from Azure", e));
                    }

                    try {
                        deletedContractFile = deleteFileFromAzure(azureBlobClient, originalContractPath, basePath);
                    } catch (Exception e) {
                        log.warn("Unsigned contract file not found on Azure for onboardingId {}. Skipping: {}", sanitize(onboardingId), e.getMessage());
                        deletedContractFile = document.getContractFilename();
                    }

                    final String finalDeletedSignedContract = deletedSignedContract;
                    final String finalDeletedContractFile = deletedContractFile;

                    document.setContractSigned(finalDeletedSignedContract);
                    document.setContractFilename(finalDeletedContractFile);

                    return documentService.updateDocumentContractFiles(document)
                            .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                            .onFailure().call(dbError -> {
                                log.error("DB update failed for onboardingId {}. Triggering Azure Rollback...", onboardingId);
                                return rollbackDeletedAzureFiles(azureBlobClient, finalDeletedSignedContract, originalSignedPath, finalDeletedContractFile, originalContractPath);
                            })
                            .replaceWith("Contract deleted successfully")
                            .invoke(ignored -> telemetryService.trackContractDeleted(onboardingId));
                })
                .onFailure().invoke(error -> {
                    log.error("deleteContract failed for onboardingId {}: {}", sanitize(onboardingId), error.getMessage());
                    telemetryService.trackContractDeleteFailed(onboardingId, error.getMessage());
                })
                .onFailure().recoverWithItem("Contract deletion skipped due to error");
    }

    @Override
    public Uni<String> deleteUserAttachments(String onboardingId) {
        log.info("START - deleteUserAttachments for onboardingId: {}", sanitize(onboardingId));

        final String basePath = documentMsConfig.getContractPath();

        return documentRepository.findUserAttachmentsByOnboardingId(onboardingId)
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .chain(documents -> {
                    if (Objects.isNull(documents) || documents.isEmpty()) {
                        log.info("No user attachments found for onboardingId: {}. Skipping deletion.", sanitize(onboardingId));
                        return Uni.createFrom().item("No user attachments to delete");
                    }

                    final int totalCount = documents.size();
                    log.info("Found {} user attachment(s) to delete for onboardingId: {}",
                            totalCount, sanitize(onboardingId));

                    Uni<List<String>> chain = Uni.createFrom().item(new ArrayList<>());
                    for (Document doc : documents) {
                        chain = chain.chain(acc -> softDeleteSingleUserAttachment(doc, basePath, onboardingId)
                                .map(deletedName -> {
                                    if (Objects.nonNull(deletedName)) {
                                        acc.add(deletedName);
                                    }
                                    return acc;
                                }));
                    }

                    return chain
                            .invoke(movedNames -> telemetryService.trackUserAttachmentsDeleted(onboardingId, movedNames))
                            .map(movedNames -> String.format(
                                    "User attachments deleted successfully: %d/%d [%s]",
                                    movedNames.size(), totalCount, String.join(", ", movedNames)));
                })
                .onFailure().invoke(error -> {
                    log.error("deleteUserAttachments failed for onboardingId {}: {}",
                            sanitize(onboardingId), error.getMessage());
                    telemetryService.trackUserAttachmentsDeleteFailed(onboardingId, error.getMessage());
                })
                .onFailure().recoverWithItem("User attachments deletion skipped due to error");
    }

    /**
     * Soft-deletes a single user attachment by moving its blob from the contracts path
     * to the configured delete path, and updating the corresponding {@code attachmentPath}
     * on the Document collection. On DB failure the blob is restored to the original path.
     *
     * @return {@code Uni<String>} emitting the {@code attachmentName} of the deleted document
     *         if the blob was moved and DB updated, or {@code null} if the attachment was
     *         skipped (missing path or blob).
     */
    private Uni<String> softDeleteSingleUserAttachment(Document document, String basePath, String onboardingId) {
        final String originalAttachmentPath = document.getAttachmentPath();
        if (Objects.isNull(originalAttachmentPath) || originalAttachmentPath.isBlank()) {
            log.warn("Skipping user attachment with empty attachmentPath: documentId={}, onboardingId={}",
                    sanitize(document.getId()), sanitize(onboardingId));
            return Uni.createFrom().nullItem();
        }

        // Path is stored as absolute blob path, validate it against traversal attempts.
        final String safeOriginalPath = DocumentFileUtils.buildAndValidateContractFilePath(
                originalAttachmentPath, basePath, true);

        final AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(document.getStorageOrigin());

        return Uni.createFrom().item(() -> {
                    try {
                        return deleteFileFromAzure(azureBlobClient, safeOriginalPath, basePath);
                    } catch (Exception e) {
                        log.warn("User attachment blob not found or move failed on Azure for documentId {}, onboardingId {}: {}. Skipping.",
                                sanitize(document.getId()), sanitize(onboardingId), e.getMessage());
                        return null;
                    }
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .chain(movedAttachmentPath -> {
                    if (Objects.isNull(movedAttachmentPath)) {
                        return Uni.createFrom().nullItem();
                    }
                    return documentRepository.updateAttachmentPathById(document.getId(), movedAttachmentPath)
                            .onFailure().retry()
                                .withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff))
                                .atMost(retryMaxAttempts)
                            .onFailure().call(dbError -> {
                                log.error("DB attachmentPath update failed for documentId {}, onboardingId {}. Rolling back Azure move...",
                                        sanitize(document.getId()), sanitize(onboardingId));
                                return rollbackDeletedAzureFile(azureBlobClient, movedAttachmentPath, safeOriginalPath);
                            })
                            .invoke(() -> document.setAttachmentPath(movedAttachmentPath))
                            .replaceWith(document.getAttachmentName());
                });
    }

    /**
     * Restores a single blob to its original path (used as compensating action when the DB
     * update fails after a soft-delete move).
     */
    private Uni<Void> rollbackDeletedAzureFile(AzureBlobClient azureBlobClient, String currentPath, String originalPath) {
        return Uni.createFrom().item(() -> {
            try {
                log.info("Rolling back user attachment to original path...");
                restoreFileInAzure(azureBlobClient, currentPath, originalPath);
                log.info("Rollback completed successfully for path {}", sanitize(originalPath));
            } catch (Exception e) {
                log.error("CRITICAL ERROR: Rollback failed for user attachment! Azure is out of sync with MongoDB.", e);
            }
            return null;
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
    }

    @Override
    public Uni<Void> uploadAggregatesCsv(UploadAggregateCsvRequest request) {
        log.info("Uploading aggregates CSV for onboardingId: {}, productId: {}",
                sanitize(request.getOnboardingId()), sanitize(request.getProductId()));
        final String filename = FILE_NAME_AGGREGATES_CSV;

        return Uni.createFrom().item(request::getCsv)
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .invoke(csvFile -> {
                    final String path = String.format("%s%s/%s",
                            documentMsConfig.getAggregatesPath(), request.getOnboardingId(), request.getProductId());
                    try {
                        blobClientProvider.clientForCurrentTenant(StorageOrigin.SYSTEM).uploadFile(path, filename, csvFile.readAllBytes());
                    } catch (IOException e) {
                        log.error("Error reading from file {} ", sanitize(path), e);
                        throw new RuntimeException("Error during Azure upload", e);
                    }
                })
                .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                .onFailure().transform(e -> {
                    log.error(
                            "Impossible to store csv aggregate for onboardingId: {}, filename: {}. Error: {}",
                            sanitize(request.getOnboardingId()), sanitize(filename), e.getMessage(), e);
                    return new InternalException(
                            GENERIC_ERROR.getCode(),
                            String.format("Error storing csv aggregate for onboardingId: %s", sanitize(request.getOnboardingId())));
                })
                .invoke(ignored -> telemetryService.trackAggregatesCsvUploaded(
                        request.getOnboardingId(), request.getProductId()))
                .replaceWithVoid();
    }

    @Override
    public Uni<RestResponse<File>> retrieveAggregatesCsv(String onboardingId, String productId) {
    return Uni.createFrom()
        .item(
            () ->
                blobClientProvider.clientForCurrentTenant(StorageOrigin.SYSTEM).getFileAsPdf(
                    String.format(
                        "%s%s/%s/%s",
                        documentMsConfig.getAggregatesPath(),
                        onboardingId,
                        productId,
                        FILE_NAME_AGGREGATES_CSV)))
        .runSubscriptionOn(Executors.newSingleThreadExecutor())
        .onItem()
        .transform(
            csv -> {
              RestResponse.ResponseBuilder<File> response =
                  RestResponse.ResponseBuilder.ok(csv, MediaType.APPLICATION_OCTET_STREAM);
              response.header(
                  HttpHeaders.CONTENT_DISPOSITION,
                  HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + FILE_NAME_AGGREGATES_CSV);
              return response.build();
            });
    }

    @Override
  public Uni<String> uploadSignedContract(String onboardingId, DocumentBuilderRequest request, boolean skipSignatureVerification,
                                          InputStream fileUpload, String fileName, boolean skipSignerIdentityCheck, int signingStep) {

    log.info("START - Uploading and verifying signed contract for onboardingId={}, productId={}, signingStep={}",
        sanitize(onboardingId), sanitize(request.getProductId()), signingStep);
    long start = System.currentTimeMillis();

    return saveInputStreamToTempFile(fileUpload, fileName)
        .chain(physicalFile ->
                handleSignedContractUpload(
                    onboardingId,
                    request,
                    skipSignatureVerification,
                    physicalFile,
                    fileName,
                    signingStep,
                    skipSignerIdentityCheck)
                .invoke(ignored -> telemetryService.trackSignedContractUploaded(onboardingId, System.currentTimeMillis() - start))
                .onTermination().invoke(() -> cleanupTempFile(physicalFile, onboardingId, request.getProductId())));
  }

    private Uni<File> saveInputStreamToTempFile(InputStream fileUpload, String fileName) {
        return Uni.createFrom().item(() -> {
            try (fileUpload) {
                Path tempPath = Files.createTempFile("signed-", "-" + fileName);
                Files.copy(fileUpload, tempPath, StandardCopyOption.REPLACE_EXISTING);
                return decodeBase64Cms(tempPath.toFile());
            } catch (IOException e) {
                throw new RuntimeException("Error during signed file creation", e);
            }
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    private Uni<String> handleSignedContractUpload(String onboardingId, DocumentBuilderRequest request,
            boolean skipSignatureVerification, File physicalFile, String fileName, int nextStep, boolean skipSignerIdentityCheck) {

        log.info("handleSignedContractUpload: onboardingId={}, nextStep={}, fileName={}",
                sanitize(onboardingId), nextStep, sanitize(fileName));

        return documentRepository.findByOnboardingId(onboardingId)
                .onFailure().retry()
                .withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff))
                .atMost(retryMaxAttempts)
                .chain(previousDocument -> documentService.handleContractDocument(request, previousDocument)
                        .onFailure().retry()
                        .withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff))
                        .atMost(retryMaxAttempts)
                        .invoke(document -> {
                            document.setSigningStep(nextStep);
                            log.info("Document id={} for onboardingId={}: signingStep set to {}",
                                    sanitize(document.getId()), sanitize(onboardingId), nextStep);
                        })
                        .chain(document -> {
                            boolean isNewlyDocument = Objects.isNull(previousDocument)
                                    || !Objects.equals(previousDocument.getId(), document.getId());

                            return signatureService.verifyContractSignature(
                                            onboardingId, physicalFile, request.getFiscalCodes(), skipSignatureVerification, skipSignerIdentityCheck)
                                    .onFailure().call(signatureError -> rollbackCreatedDocumentAfterSignatureFailure(
                                            isNewlyDocument, document))
                                    .replaceWith(document);
                        })
                        .chain(document -> {
                            String signedName = buildSignedFileName(document, fileName, onboardingId, nextStep);
                            log.info("Uploading signed contract for onboardingId={}, signingStep={}, blobFileName={}",
                                    sanitize(onboardingId), nextStep, sanitize(signedName));
                            return uploadToAzureAndUpdateDb(document, physicalFile, signedName);
                        }));
    }

    private Uni<Void> rollbackCreatedDocumentAfterSignatureFailure(boolean isNewlyDocument, Document document) {
        if (!isNewlyDocument) {
            log.warn("Signature verification failed for onboardingId={}. Reused document id={} not deleted.",
                    sanitize(document.getRootOnboardingId()), sanitize(document.getId()));
            return Uni.createFrom().voidItem();
        }

        return documentService.deleteDocumentById(document.getId())
                .onFailure()
                .retry()
                .withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff))
                .atMost(retryMaxAttempts)
                .invoke(deleted -> {
                    if (Boolean.TRUE.equals(deleted)) {
                        log.warn("Signature verification failed for onboardingId={}. Rollback deleted document id={}",
                                sanitize(document.getRootOnboardingId()), sanitize(document.getId()));
                    } else {
                        log.warn("Signature verification failed for onboardingId={}. Rollback found no document to delete for id={}",
                                sanitize(document.getRootOnboardingId()), sanitize(document.getId()));
                    }
                })
                .onFailure().invoke(error -> log.error(
                        "Signature verification rollback failed for onboardingId={}, documentId={}",
                        sanitize(document.getRootOnboardingId()), sanitize(document.getId()), error))
                .onFailure().recoverWithNull().replaceWithVoid();
    }

    private String buildSignedFileName(Document document, String originalFileName, String onboardingId, int signingStep) {
        String extension = DocumentFileUtils.getFileExtension(originalFileName);
        String baseName = Optional.ofNullable(document.getContractFilename()).orElse(onboardingId);
        String stepSuffix = (signingStep > 1) ? "_step" + signingStep : "";
        return "signed" + stepSuffix + "_" + DocumentFileUtils.replaceFileExtension(baseName, extension);
    }

    private void cleanupTempFile(File physicalFile, String onboardingId, String productId) {
        if (!physicalFile.delete()) {
            log.warn("Unable to delete temporary file: {}", sanitize(physicalFile.getAbsolutePath()));
        }
        log.info("END - Uploading and verifying signed contract for onboardingId={}, productId={}",
                sanitize(onboardingId), sanitize(productId));
    }


    // ==================== Private Reactive I/O isolation methods ====================

    private Uni<File> fetchPdfFromAzureAsync(
        Document document, String onboardingId, boolean isSigned) {
        AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(document.getStorageOrigin());
        return Uni.createFrom().item(() -> {
                    String filePath = isSigned
                            ? document.getContractSigned()
                            : DocumentFileUtils.getContractNotSigned(onboardingId, documentMsConfig.getContractPath(), document.getContractFilename());

                    return azureBlobClient.getFileAsPdf(filePath);
                })
                .runSubscriptionOn(Infrastructure.getDefaultExecutor());
    }

    private Uni<Void> verifyAttachmentDoesNotExist(DocumentBuilderRequest request) {
        return documentService.existsAttachment(request.getOnboardingId(), request.getAttachmentName())
                .onItem().transformToUni(exists -> {
                    if (Boolean.TRUE.equals(exists)) {
                        return Uni.createFrom().failure(
                                new UpdateNotAllowedException(
                                        ATTACHMENT_UPLOAD_ERROR.getCode(),
                                        ATTACHMENT_UPLOAD_ERROR.getMessage()));
                    }
                    return Uni.createFrom().voidItem();
                });
    }

    private String performSecurityValidationsAndGetDigest(DocumentBuilderRequest request, FormItem file) {
        File fileToUpload = file.getFile();
        DocumentFileUtils.validateUploadedFile(fileToUpload);

        if (signatureService.isSignatureVerificationEnabled()) {
            signatureService.verifySignature(fileToUpload);
        }

        String templateDigest = getTemplateDigest(request.getTemplatePath());
        return signatureService.verifyUploadedFileDigest(file, templateDigest, false);
    }

    private Uni<Void> uploadToAzureReactive(Document document, FormItem file) {
        return Uni.createFrom().voidItem()
                .invoke(() -> uploadFileToAzure(
                        document.getStorageOrigin(),
                        document.getContractFilename(),
                        document.getOnboardingId(),
                        file.getFile()
                ))
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
    }

    public String getTemplateDigest(String documentTemplatePath) {
        log.info("Retrieving template and computing digest (templatePath={})", sanitize(documentTemplatePath));
        Objects.requireNonNull(documentTemplatePath, "Document template path must not be null");

        File templateFile = templateStorage.getFileAsPdf(documentTemplatePath);
        DSSDocument templateDocument = new FileDocument(templateFile);

        DSSDocument templatePdf = signatureService.extractPdfFromSignedContainer(
                SignedDocumentValidator.fromDocument(templateDocument),
                templateDocument
        );

        SignedDocumentValidator templatePdfValidator = SignedDocumentValidator.fromDocument(templatePdf);
        String templateDigest = signatureService.computeDigestOfSignedRevision(templatePdfValidator, templatePdf);

        log.debug("Template content digest (base64): {}", templateDigest);
        return templateDigest;
    }

    private Uni<Document> persistAttachment(DocumentBuilderRequest request, String digest, boolean isP7M) {
        Document document = createBaseDocument(
                request.getOnboardingId(),
                request.getProductId(),
                request.getTemplatePath(),
                request.getTemplateVersion()
        );

        document.setChecksum(digest);
        document.setType(ATTACHMENT);
        document.setAttachmentName(request.getAttachmentName());
        document.setCreatedAt(LocalDateTime.now());
        document.setUpdatedAt(LocalDateTime.now());
        document.setRootOnboardingId(request.getOnboardingId());
        document.setStorageOrigin(StorageOrigin.SYSTEM);

        String signedContractFileName = extractFileName(request.getTemplatePath());
        String filename = String.format("signed_%s", signedContractFileName);
        if (isP7M) {
            filename = String.format("%s.p7m", filename);
        }
        document.setContractFilename(filename);
        document.setContractSigned(DocumentFileUtils.getAttachmentByOnboarding(request.getOnboardingId(), documentMsConfig.getContractPath(), filename));

        return documentRepository.persist(document).replaceWith(document);
    }

    private String uploadFileToAzure(StorageOrigin storageOrigin, String filename, String onboardingId, File signedFile) throws InternalException {
        final String path = String.format("%s%s", pathContracts, onboardingId).concat("/attachments");

        try {
            DocumentFileUtils.validateUploadedFile(signedFile);
            return blobClientProvider.clientForCurrentTenant(storageOrigin).uploadFile(path, filename, Files.readAllBytes(signedFile.toPath()));
        } catch (IOException e) {
            throw new InternalException(GENERIC_ERROR.getCode(),
                    "Error on upload contract for onboarding with id " + onboardingId);
        }
    }

    // ==================== Common utility methods ====================

    private Uni<CreatePdfResponse> uploadAndBuildResponse(PdfContext ctx, String documentType) {
        return Uni.createFrom().item(() -> {
            try {
                blobClientProvider.clientForCurrentTenant(StorageOrigin.SYSTEM).uploadFile(ctx.storagePath, ctx.filename, Files.readAllBytes(ctx.pdfFile.toPath()));
                return CreatePdfResponse.builder()
                        .storagePath(ctx.storagePath + PATH_SEPARATOR + ctx.filename)
                        .filename(ctx.filename)
                        .build();
            } catch (IOException e) {
                throw new InternalException(
                        String.format("Cannot upload %s PDF, message: %s", documentType, e.getMessage()), "0032");
            }
        }).runSubscriptionOn(Infrastructure.getDefaultExecutor());
    }

    // ==================== Contract-specific methods ====================


    private Uni<PdfContext> buildContractContextAsync(ContractPdfRequest request) {
        return Uni.createFrom().item(() -> {
            try {
                File pdfFile = DocumentFileUtils.isPdfFile(request.getContractTemplatePath())
                        ? templateStorage.getFileAsPdf(request.getContractTemplatePath())
                        : pdfGenerationService.generateContractPdf(
                        templateStorage.getFileAsText(request.getContractTemplatePath()),
                        request);

                String filename = DocumentFileUtils.buildFilename(PDF_FORMAT_FILENAME, request.getProductName(), null);
                String storagePath = DocumentFileUtils.buildContractStoragePath(request.getOnboardingId(), documentMsConfig.getContractPath());
                return new PdfContext(pdfFile, filename, storagePath);
            } catch (IOException e) {
                throw new InternalException(String.format("Cannot create contract PDF, message: %s", e.getMessage()), "0031");
            }
        }).runSubscriptionOn(Infrastructure.getDefaultExecutor());
    }

    private Uni<PdfContext> buildAttachmentContextAsync(AttachmentPdfRequest request) {
        return Uni.createFrom().item(() -> {
            try {
                String filename = DocumentFileUtils.buildFilename("%s", request.getProductName(), request.getAttachmentName());
                File pdfFile = DocumentFileUtils.isPdfFile(request.getAttachmentTemplatePath())
                        ? templateStorage.getFileAsPdf(request.getAttachmentTemplatePath())
                        : pdfGenerationService.generateAttachmentPdf(
                        templateStorage.getFileAsText(request.getAttachmentTemplatePath()),
                        request,
                        filename);

                String storagePath = DocumentFileUtils.buildAttachmentStoragePath(request.getOnboardingId(), documentMsConfig.getContractPath());
                return new PdfContext(pdfFile, filename, storagePath);
            } catch (IOException e) {
                throw new InternalException(String.format("Cannot create attachment PDF, message: %s", e.getMessage()), "0033");
            }
        }).runSubscriptionOn(Infrastructure.getDefaultExecutor());
    }

    private Uni<PdfContext> signPdfContextAsync(PdfContext ctx, ContractPdfRequest request) {
        return signatureService.signDocument(
                ctx.pdfFile,
                request.getInstitution().getDescription(),
                request.getProductId()
        ).map(signedFile -> new PdfContext(signedFile, ctx.filename, ctx.storagePath));
    }

    /**
     * Deletes a file from Azure Blob Storage by moving it to the delete path and removing the original file.
     *
     * @param azureBlobClient the Azure Blob client
     * @param filePath the path of the file to delete
     * @param basePath the base path to replace with the delete path
     * @return the path of the deleted file
     * @throws IOException if an I/O error occurs
     */
    private String deleteFileFromAzure(AzureBlobClient azureBlobClient, String filePath, String basePath) throws IOException {
        File temporaryFile = azureBlobClient.retrieveFile(filePath);
        String deletedFileName = filePath.replace(basePath, documentMsConfig.getDeletePath());

        try {
            azureBlobClient.uploadFilePath(deletedFileName, Files.readAllBytes(temporaryFile.toPath()));
            azureBlobClient.removeFile(filePath);
            return deletedFileName;
        } finally {
            if (temporaryFile != null && temporaryFile.exists()) {
                boolean isDeleted = temporaryFile.delete();
                if (!isDeleted) {
                    log.warn("Unable to delete local temporary file: {}", sanitize(temporaryFile.getAbsolutePath()));
                }
            }
        }
    }

    private File validateAndExtractSignedFile(File contract, String contractSignedPath, boolean downloadP7MFile) {
        contract = decodeBase64Cms(contract);
        if (contractSignedPath.endsWith(".pdf")) {
            DocumentFileUtils.isPdfValid(contract);
            return contract;
        } else {
            isP7mValid(contract);
            File extractedFile = signatureService.extractFile(contract);
            DocumentFileUtils.isPdfValid(extractedFile);
            log.info("Extracted PDF from signed container for contractSignedPath={}, downloadP7MFile={}", sanitize(contractSignedPath), downloadP7MFile);
            return downloadP7MFile ? contract : extractedFile;
        }
    }

    /**
     * Decodes Base64 text representing a DER sequence in place for signature processing.
     * Binary data and content that is not Base64-encoded DER are unchanged.
     */
    private File decodeBase64Cms(File file) {
        try {
            byte[] content = Files.readAllBytes(file.toPath());
            if (content.length == 0 || content[0] == 0x30) {
                return file;
            }

            String encoded = new String(content, StandardCharsets.US_ASCII);
            if (!encoded.matches("[A-Za-z0-9+/=\\s]+")) {
                return file;
            }

            Optional<byte[]> decoded = decodeBase64(encoded);
            if (decoded.isEmpty()) {
                return file;
            }

            byte[] cms = decoded.get();
            if (cms.length > 0 && cms[0] == 0x30) {
                Files.write(file.toPath(), cms);
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to normalize signed CMS file", e);
        }
    }

    private Optional<byte[]> decodeBase64(String encoded) {
        try {
            return Optional.of(Base64.getMimeDecoder().decode(encoded));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Uni<File> fetchFileFromBlob(String filePath, StorageOrigin storageOrigin) {
        AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(storageOrigin);
        return Uni.createFrom().item(() -> azureBlobClient.retrieveFile(filePath))
                .runSubscriptionOn(Infrastructure.getDefaultExecutor());
    }

    private RestResponse<File> buildDownloadResponse(File file, Document document, boolean isSigned) {
        String filename = getCurrentContractName(document, isSigned);
        return RestResponse.ResponseBuilder.ok(file, MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, HTTP_HEADER_VALUE_ATTACHMENT_FILENAME + filename)
                .build();
    }

    private record PdfContext(File pdfFile, String filename, String storagePath) {
    }

    // ==========================================
    // METODI DI UTILITÀ PER IL ROLLBACK
    // ==========================================

    private Uni<Void> rollbackDeletedAzureFiles(AzureBlobClient azureBlobClient, String currentSignedPath, String originalSignedPath,
                                                String currentContractPath, String originalContractPath) {
        return Uni.createFrom().item(() -> {
            try {
                log.info("Rolling back files to original paths...");
                restoreFileInAzure(azureBlobClient, currentSignedPath, originalSignedPath);
                restoreFileInAzure(azureBlobClient, currentContractPath, originalContractPath);
                log.info("Rollback completed successfully.");
            } catch (Exception e) {
                log.error("CRITICAL ERROR: Rollback failed! Azure is out of sync with MongoDB.", e);
            }
            return null;
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
    }

    /**
     * Helper per gestire l'upload fisico su Azure, l'aggiornamento su Mongo e l'eventuale Rollback.
     *
     * @param document     il documento da aggiornare
     * @param physicalFile il file firmato da caricare
     * @param signedName   il nome finale del file su Azure (pre-calcolato dal chiamante)
     */
    private Uni<String> uploadToAzureAndUpdateDb(Document document, File physicalFile, String signedName) {
        String onboardingId = document.getOnboardingId();
        String baseName = Optional.ofNullable(document.getContractFilename()).orElse(onboardingId);

        DocumentFileUtils.validateUploadedFile(physicalFile);

        String azurePath = documentMsConfig.getContractPath() + onboardingId;
        AzureBlobClient azureBlobClient = blobClientProvider.clientForCurrentTenant(document.getStorageOrigin());

        return Uni.createFrom().item(() -> {
                    try {
                        return azureBlobClient.uploadFile(azurePath, signedName, Files.readAllBytes(physicalFile.toPath()));
                    } catch (IOException e) {
                        throw new RuntimeException("Error uploading signed contract to Azure", e);
                    }
                })
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)

                .chain(uploadedPath -> {
                    document.setContractSigned(uploadedPath);
                    document.setContractFilename(baseName);

                    return documentService.updateDocumentContractFilesById(document)
                            .onFailure().retry().withBackOff(Duration.ofMillis(retryMinBackoff), Duration.ofMillis(retryMaxBackoff)).atMost(retryMaxAttempts)
                            .onFailure().call(dbError -> {
                                log.error("DB update failed for onboardingId {}. Rolling back Azure upload: {}",
                                        sanitize(onboardingId), uploadedPath);
                                return rollbackAzureUpload(uploadedPath, azureBlobClient);
                            })
                            .replaceWith(uploadedPath);
                });
    }

    /**
     * Transazione di compensazione (Saga Pattern) per l'UPLOAD:
     * elimina il file orfano da Azure se il DB va in errore.
     */
    private Uni<Void> rollbackAzureUpload(String uploadedPath, AzureBlobClient azureBlobClient) {
        return Uni.createFrom().item(() -> {
            try {
                azureBlobClient.removeFile(uploadedPath);
                log.info("Rollback completed successfully: deleted orphan file {}", uploadedPath);
            } catch (Exception e) {
                log.error("CRITICAL ERROR: Rollback failed! Orphan file left in Azure at path: {}", uploadedPath, e);
            }
            return null;
        }).runSubscriptionOn(Infrastructure.getDefaultWorkerPool()).replaceWithVoid();
    }

    private void restoreFileInAzure(AzureBlobClient azureBlobClient, String currentPath, String originalPath) throws IOException {
        if (Objects.isNull(currentPath) || Objects.isNull(originalPath)) return;

        File temporaryFile = azureBlobClient.retrieveFile(currentPath);
        try {
            azureBlobClient.uploadFilePath(originalPath, Files.readAllBytes(temporaryFile.toPath()));
            azureBlobClient.removeFile(currentPath);
        } finally {
            if (Objects.nonNull(temporaryFile) && temporaryFile.exists() && !temporaryFile.delete()) {
                log.warn("Unable to delete temporary local file during rollback: {}", sanitize(temporaryFile.getAbsolutePath()));
            }
        }
    }
}
