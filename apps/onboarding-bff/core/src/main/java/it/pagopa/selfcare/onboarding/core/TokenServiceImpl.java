package it.pagopa.selfcare.onboarding.core;

import it.pagopa.selfcare.onboarding.connector.api.DocumentMsConnector;
import it.pagopa.selfcare.onboarding.connector.api.OnboardingMsConnector;
import it.pagopa.selfcare.onboarding.connector.api.ProductMsConnector;
import it.pagopa.selfcare.onboarding.connector.exceptions.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.AvailableDocuments;
import it.pagopa.selfcare.onboarding.connector.model.onboarding.OnboardingData;
import it.pagopa.selfcare.onboarding.connector.model.product.AttachmentTemplate;
import it.pagopa.selfcare.onboarding.connector.model.product.Product;
import it.pagopa.selfcare.onboarding.connector.model.product.RequiredDocumentModel;
import it.pagopa.selfcare.onboarding.connector.model.product.StorageOrigin;
import lombok.extern.slf4j.Slf4j;
import org.owasp.encoder.Encode;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class TokenServiceImpl implements TokenService {

    private final OnboardingMsConnector onboardingMsConnector;
    private final DocumentMsConnector documentMsConnector;
    private final ProductAzureService productAzureService;
    private final ProductMsConnector productMsConnector;

    private static final String ONBOARDING_ID_REQUIRED_MESSAGE = "OnboardingId is required";
    private static final String TOKEN_ID_IS_REQUIRED = "TokenId is required";

    public TokenServiceImpl(OnboardingMsConnector onboardingMsConnector,
                            DocumentMsConnector documentMsConnector,
                            ProductAzureService productAzureService,
                            ProductMsConnector productMsConnector) {
        this.onboardingMsConnector = onboardingMsConnector;
        this.documentMsConnector = documentMsConnector;
        this.productAzureService = productAzureService;
      this.productMsConnector = productMsConnector;
    }

    @Override
    public OnboardingData verifyOnboarding(String onboardingId) {
        log.trace("verifyOnboarding start");
        log.debug("verifyOnboarding id = {}", onboardingId);
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        OnboardingData onboardingData = onboardingMsConnector.getOnboarding(onboardingId);
        Optional.ofNullable(onboardingData.getProductId())
                .map(productId -> productAzureService.getProduct(productId, null))
                .ifPresent(product -> onboardingData.setExpirationDays(product.getExpirationDate()));
        log.debug("verifyOnboarding result = success");
        log.trace("verifyOnboarding end");
        return onboardingData;
    }

    @Override
    public void approveOnboarding(String onboardingId, String userUid) {
        log.trace("approveOnboarding start");
        log.debug("approveOnboarding id = {}", onboardingId);
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        onboardingMsConnector.approveOnboarding(onboardingId, userUid);
        log.debug("approveOnboarding result = success");
        log.trace("approveOnboarding end");
    }

    @Override
    public void rejectOnboarding(String onboardingId, String reason, String userUid) {
        log.trace("rejectOnboarding start");
        log.debug("rejectOnboarding id = {}", onboardingId);
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        onboardingMsConnector.rejectOnboarding(onboardingId, reason, userUid);
        log.debug("rejectOnboarding result = success");
        log.trace("rejectOnboarding end");
    }

    @Override
    public OnboardingData getOnboardingWithUserInfo(String onboardingId) {
        log.trace("getOnboardingWithUserInfo start");
        log.debug("getOnboardingWithUserInfo id = {}", onboardingId);
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        OnboardingData onboardingData = onboardingMsConnector.getOnboardingWithUserInfo(onboardingId);
        log.debug("getOnboardingWithUserInfo result = success");
        log.trace("getOnboardingWithUserInfo end");
        return onboardingData;
    }

    @Override
    public void completeTokenV2(String onboardingId, MultipartFile contract) {
        log.trace("completeTokenAsync start");
        log.debug("completeTokenAsync id = {}", onboardingId);
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        onboardingMsConnector.onboardingTokenComplete(onboardingId, contract);
        log.debug("completeTokenAsync result = success");
        log.trace("completeTokenAsync end");
    }

    @Override
    public void completeOnboardingUsers(String onboardingId, MultipartFile contract) {
        log.trace("completeOnboardingUsersAsync start");
        log.debug("completeOnboardingUsersAsync id = {}", onboardingId);
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        onboardingMsConnector.onboardingUsersComplete(onboardingId, contract);
        log.debug("completeOnboardingUsersAsync result = success");
        log.trace("completeOnboardingUsersAsync end");
    }

    @Override
    public Resource getContract(String onboardingId) {
        log.trace("getContract start");
        log.debug("getContract id = {}", onboardingId);
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        Resource resource = documentMsConnector.getContract(onboardingId);
        log.debug("getContract result = success");
        log.trace("getContract end");
        return resource;
    }

    @Override
    public Resource getContractSigned(String onboardingId) {
        log.trace("getContractSigned start");
        log.debug("getContractSigned id = {}", Encode.forJava(onboardingId));
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        Resource resource = documentMsConnector.getContractSigned(onboardingId);
        log.debug("getContractSigned result = success");
        log.trace("getContractSigned end");
        return resource;
    }

    @Override
    public Resource getTemplateAttachment(String onboardingId, String filename) {
        log.trace("getTemplateAttachment start");
        log.debug("getTemplateAttachment id = {}, filename = {}",  Encode.forJava(onboardingId),  Encode.forJava(filename));
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        Assert.notNull(filename, "filename is required");
        OnboardingData onboarding = onboardingMsConnector.getOnboarding(onboardingId);
        Product product = productAzureService.getProductValid(onboarding.getProductId());
        String templatePath = getAttachmentTemplate(filename, onboarding, product).getTemplatePath();
        Resource resource = documentMsConnector.getTemplateAttachment(onboarding, filename, templatePath);
        log.debug("getTemplateAttachment result = success");
        log.trace("getTemplateAttachment end");
        return resource;
    }

    private AttachmentTemplate getAttachmentTemplate(String attachmentName, OnboardingData onboarding, Product product) {
        String institutionType = onboarding.getInstitutionType() == null ? null : onboarding.getInstitutionType().name();
        return Optional.ofNullable(product.getInstitutionContractTemplate(institutionType).getAttachments())
                .orElse(List.of())
                .stream()
                .filter(a -> attachmentName.equals(a.getName()))
                .findFirst()
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                String.format("Attachment with name %s not found", attachmentName)
                        )
                );
    }

    @Override
    public Resource getAttachment(String onboardingId, String filename) {
        log.trace("getAttachment start");
        log.debug("getAttachment id = {}, filename = {}",  Encode.forJava(onboardingId),  Encode.forJava(filename));
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        Assert.notNull(filename, "filename is required");
        Resource resource = documentMsConnector.getAttachment(onboardingId, filename);
        log.debug("getAttachment result = success");
        log.trace("getAttachment end");
        return resource;
    }

    @Override
    public Resource getAggregatesCsv(String onboardingId, String productId) {
        log.trace("getAggregatesCsv start");
        log.debug("getAggregatesCsv id = {}, productId = {}", Encode.forJava(onboardingId), Encode.forJava(productId));
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        Assert.notNull(productId, "ProductId is required");
        Resource resource = documentMsConnector.getAggregatesCsv(onboardingId, productId);
        log.debug("getAggregatesCsv result = success");
        log.trace("getAggregatesCsv end");
        return resource;
    }

    @Override
    public void uploadAttachment(String tenantId, String onboardingId, MultipartFile attachment,
                                 String attachmentName, String attachmentId, String attachmentDescription) {
        log.trace("uploadAttachment start");
        log.debug("uploadAttachment id = {}, filename = {}",  Encode.forJava(onboardingId),  Encode.forJava(attachmentName));
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        Assert.notNull(attachmentName, "filename is required");
        Assert.notNull(attachment, "file is required");
        OnboardingData onboarding = onboardingMsConnector.getOnboarding(onboardingId);

        Optional<RequiredDocumentModel> requiredDocument = findRequiredDocument(tenantId, onboarding, attachmentId);
        boolean userStorage = requiredDocument
                .map(RequiredDocumentModel::getStorageOrigin)
                .map(so -> so == StorageOrigin.USER)
                .orElse(false);

        if (userStorage) {
          Integer maxDocumentsRequired = requiredDocument
                  .map(RequiredDocumentModel::getMaxDocumentsRequired)
                  .orElse(1);
          log.info("Upload attachment {} for onboardingId {} on user storage", Encode.forJava(attachmentName), Encode.forJava(onboardingId));
          documentMsConnector.uploadUserAttachment(
              onboardingId,
              attachment,
              onboarding.getProductId(),
              attachmentId,
              attachmentDescription,
              attachmentName,
              maxDocumentsRequired);
        } else {
          Product product = productAzureService.getProductValid(onboarding.getProductId());
          AttachmentTemplate template = getAttachmentTemplate(attachmentName, onboarding, product);
          log.info("Upload attachment {} for onboardingId {} on system storage", Encode.forJava(attachmentName), Encode.forJava(onboardingId));
          documentMsConnector.uploadAttachment(
            onboardingId, attachment, attachmentName, product.getId(), template);
        }
        log.debug("getAttachment result = success");
        log.trace("getAttachment end");
    }

    private Optional<RequiredDocumentModel> findRequiredDocument(String tenantId, OnboardingData onboarding, String attachmentId) {
      return productMsConnector
          .getRequiredDocuments(
              Encode.forJava(tenantId),
              onboarding.getProductId(),
              onboarding.getInstitutionType().name(),
              onboarding.getInstitutionUpdate().getOrigin())
          .stream()
          .filter(doc -> doc.getId().equals(attachmentId))
          .findFirst();
    }

    @Override
    public HttpStatusCode headAttachment(String onboardingId, String filename) {
        log.trace("headAttachment start");
        log.debug("headAttachment id = {}, filename = {}",  Encode.forJava(onboardingId),  Encode.forJava(filename));
        Assert.notNull(onboardingId, TOKEN_ID_IS_REQUIRED);
        Assert.notNull(filename, "filename is required");
        HttpStatusCode resource = documentMsConnector.headAttachment(onboardingId, filename);
        log.debug("headAttachment result {}", resource.value());
        log.trace("headAttachment end");
        return resource;
    }

    @Override
    public AvailableDocuments getAvailableDocuments(String onboardingId) {
        log.trace("getAvailableDocuments start");
        log.debug("getAvailableDocuments onboardingId = {}", Encode.forJava(onboardingId));
        Assert.notNull(onboardingId, ONBOARDING_ID_REQUIRED_MESSAGE);
        AvailableDocuments result = documentMsConnector.getAvailableDocuments(onboardingId);
        log.debug("getAvailableDocuments result = success");
        log.trace("getAvailableDocuments end");
        return result;
    }
}
