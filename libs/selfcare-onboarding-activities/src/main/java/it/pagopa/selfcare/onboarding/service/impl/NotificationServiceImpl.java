package it.pagopa.selfcare.onboarding.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.mailer.Mail;
import io.vertx.ext.mail.SMTPException;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.config.MailTemplatePathConfig;
import it.pagopa.selfcare.onboarding.config.MailTemplatePlaceholdersConfig;
import it.pagopa.selfcare.onboarding.config.TenantMailSettings;
import it.pagopa.selfcare.onboarding.storage.ContractBlobClientProvider;
import it.pagopa.selfcare.onboarding.dto.FileMailData;
import it.pagopa.selfcare.onboarding.dto.NotificationMailRequest;
import it.pagopa.selfcare.onboarding.dto.NotificationMailType;
import it.pagopa.selfcare.onboarding.dto.SendMailInput;
import it.pagopa.selfcare.onboarding.entity.MailTemplate;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflow;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.UncertainMailDeliveryException;
import it.pagopa.selfcare.onboarding.service.ContractService;
import it.pagopa.selfcare.onboarding.service.NotificationService;
import it.pagopa.selfcare.onboarding.utils.ProductConfigUtils;
import org.openapi.quarkus.product_json.model.EmailTemplateConfig;
import org.openapi.quarkus.product_json.model.ProductResponse;
import jakarta.enterprise.context.ApplicationScoped;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.text.StringSubstitutor;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.util.*;

import javax.net.ssl.SSLHandshakeException;

import static it.pagopa.selfcare.onboarding.utils.GenericError.ERROR_DURING_SEND_MAIL;

@ApplicationScoped
public class NotificationServiceImpl implements NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationServiceImpl.class);

    public static final String FORMAT_STRING_MSG = "%s: %s";
    public static final String PAGOPA_LOGO_FILENAME = "pagopa-logo.png";
    private final TenantMailSettings mailSettings;
    private final ContractBlobClientProvider contractBlobClientProvider;
    private final ObjectMapper objectMapper;
    private final ContractService contractService;
    private final boolean destinationMailTest;
    private final String destinationMailTestAddress;

    public NotificationServiceImpl(TenantMailSettings mailSettings,
                                      ContractBlobClientProvider contractBlobClientProvider, ObjectMapper objectMapper, ContractService contractService,
                                      @ConfigProperty(name = "onboarding-functions.destination-mail-test") Boolean destinationMailTest,
                                      @ConfigProperty(name = "onboarding-functions.destination-mail-test-address") String destinationMailTestAddress) {
        this.mailSettings = mailSettings;
        this.contractBlobClientProvider = contractBlobClientProvider;
        this.objectMapper = objectMapper;
        this.contractService = contractService;
        this.destinationMailTest = destinationMailTest;
        this.destinationMailTestAddress = destinationMailTestAddress;
    }

    private MailTemplatePlaceholdersConfig placeholders() {
        return mailSettings.current().templatePlaceholders();
    }

    private MailTemplatePathConfig paths() {
        return mailSettings.current().templatePaths();
    }

    @Override
    public String rejectOnboardingUrl() {
        return placeholders().rejectOnboardingUrlValue();
    }

    @Override
    public void sendMail(NotificationMailRequest notificationMailRequest) {
        log.info(
                "Preparing notification mail - type: {}, templatePath: {}, recipients: {}, hasAttachment: {}, prefixSubjectPresent: {}",
                notificationMailRequest.getType(),
                notificationMailRequest.getTemplatePath(),
                Optional.ofNullable(notificationMailRequest.getDestinationMails()).map(List::size).orElse(0),
                Objects.nonNull(notificationMailRequest.getFileMailData()),
                Objects.nonNull(notificationMailRequest.getPrefixSubject()));
        try {
            List<String> destinationMails = notificationMailRequest.getDestinationMails();
            String templateName = notificationMailRequest.getTemplatePath();
            Map<String, String> mailParameters = notificationMailRequest.getMailParameters();
            String prefixSubject = notificationMailRequest.getPrefixSubject();
            FileMailData fileMailData = notificationMailRequest.getFileMailData();

            if (destinationMailTest) {
                log.warn(
                        "Destination mail test mode enabled - overriding recipient list with test address: {}",
                        destinationMailTestAddress);
            }

            // Dev mode send mail to test digital address
            String destination = destinationMailTest
                    ? destinationMailTestAddress
                    : destinationMails.get(0);

            log.info(
                    "Loading mail template - templatePath: {}, destination: {}, prefixSubjectPresent: {}",
                    templateName,
                    destination,
                    Objects.nonNull(prefixSubject));
            String template = contractBlobClientProvider.forCurrentTenant().getFileAsText(templateName);
            MailTemplate mailTemplate = objectMapper.readValue(template, MailTemplate.class);
            String html = StringSubstitutor.replace(mailTemplate.getBody(), mailParameters);

            final String subject = Optional.ofNullable(prefixSubject).map(value -> String.format(FORMAT_STRING_MSG, value, mailTemplate.getSubject())).orElse(mailTemplate.getSubject());
            TenantMailSettings.MailSettings settings = mailSettings.current();
            log.info(
                    "Mail template resolved - templatePath: {}, destination: {}, hasAttachment: {}, emailServiceAvailable: {}",
                    templateName,
                    destination,
                    Objects.nonNull(fileMailData),
                    settings.emailServiceAvailable());

            Mail mail = Mail
                    .withHtml(destination, subject, html)
                    .setFrom(settings.sender());

            if (Objects.nonNull(fileMailData)) {
                mail.addAttachment(fileMailData.getName(), fileMailData.getData(), fileMailData.getContentType());
            }

            send(settings, mail);

            log.info(
                    "Mail send completed - destination: {}, subject: {}, templatePath: {}",
                    destination,
                    subject,
                    templateName);
        } catch (Exception e) {
            log.error(
                    "Mail send failed - templatePath: {}, errorType: {}, errorMessage: {}",
                    notificationMailRequest.getTemplatePath(),
                    e.getClass().getSimpleName(),
                    e.getMessage());
            if (e instanceof UncertainMailDeliveryException uncertain) {
                throw uncertain;
            }
            throw new GenericOnboardingException(ERROR_DURING_SEND_MAIL.getMessage(), e);
        }
    }

    @Override
    public void sendMailRegistration(String institutionName, String destination, String name, String username, String productName, String expirationDate) {

        // Prepare data for email
        Map<String, String> mailParameters = new HashMap<>();
        mailParameters.put(placeholders().productName(), productName);
        Optional.ofNullable(name).ifPresent(value -> mailParameters.put(placeholders().notificationRequesterName(), value));
        Optional.ofNullable(username).ifPresent(value -> mailParameters.put(placeholders().notificationRequesterSurname(), value));
        mailParameters.put(placeholders().institutionDescription(), institutionName);
        mailParameters.put(placeholders().expirationDate(), expirationDate);

        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.REGISTRATION)
                .destinationMails(List.of(destination))
                .templatePath(paths().registrationRequestPath())
                .mailParameters(mailParameters)
                .prefixSubject(productName)
                .build());
    }

    @Override
    public void sendMailRegistrationApprove(String institutionName, String name, String username, String productName, String onboardingId) {
        sendMailOnboardingOrRegistrationApprove(
                institutionName,
                name,
                username,
                productName,
                onboardingId,
                paths().registrationApprovePath(),
                NotificationMailType.REGISTRATION_APPROVE);
    }

    @Override
    public void sendMailOnboardingApprove(String institutionName, String name, String username, String productName, String onboardingId) {
        sendMailOnboardingOrRegistrationApprove(
                institutionName,
                name,
                username,
                productName,
                onboardingId,
                paths().onboardingApprovePath(),
                NotificationMailType.ONBOARDING_APPROVE);
    }


    private void sendMailOnboardingOrRegistrationApprove(String institutionName, String name, String username, String productName, String onboardingId, String templatePath, NotificationMailType notificationMailType) {
        // Prepare data for email
        Map<String, String> mailParameters = new HashMap<>();
        mailParameters.put(placeholders().productName(), productName);
        Optional.ofNullable(name).ifPresent(value -> mailParameters.put(placeholders().notificationRequesterName(), value));
        Optional.ofNullable(username).ifPresent(value -> mailParameters.put(placeholders().notificationRequesterSurname(), value));
        mailParameters.put(placeholders().institutionDescription(), institutionName);
        StringBuilder adminApproveLink = new StringBuilder(placeholders().adminLink());
        mailParameters.put(placeholders().confirmTokenName(), adminApproveLink.append(onboardingId).toString());

        sendMail(NotificationMailRequest.builder()
                .type(notificationMailType)
                .destinationMails(List.of(mailSettings.current().notificationAdminEmail()))
                .templatePath(templatePath)
                .mailParameters(mailParameters)
                .prefixSubject(productName)
                .build());
    }

    private void sendMailRegistrationForContractWithResolvedTemplate(String onboardingId, String destination, String name, String username, String productName, String institutionName, String templatePath, String confirmTokenUrl, String expirationDate) {

        // Prepare data for email
        Map<String, String> mailParameters = new HashMap<>();
        mailParameters.put(placeholders().productName(), productName);
        Optional.ofNullable(name).ifPresent(value -> mailParameters.put(placeholders().userName(), value));
        Optional.ofNullable(username).ifPresent(value -> mailParameters.put(placeholders().userSurname(), value));
        mailParameters.put(placeholders().rejectTokenName(), placeholders().rejectTokenPlaceholder() + onboardingId);
        mailParameters.put(placeholders().confirmTokenName(), confirmTokenUrl + onboardingId);
        mailParameters.put(placeholders().institutionDescription(), institutionName);
        mailParameters.put(placeholders().expirationDate(), expirationDate);

        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.REGISTRATION_CONTRACT)
                .destinationMails(List.of(destination))
                .templatePath(templatePath)
                .mailParameters(mailParameters)
                .prefixSubject(productName)
                .build());
    }

    private void sendMailRegistrationForContractWithResolvedTemplate(SendMailInput sendMailInput, String confirmTokenUrl, String expirationDate, OnboardingWorkflow onboardingWorkflow) {
        // Prepare data for email
        Onboarding onboarding = onboardingWorkflow.getOnboarding();
        final String onboardingId = onboarding.getId();
        Map<String, String> mailParameters = new HashMap<>();
        mailParameters.put(placeholders().productName(), sendMailInput.getProduct().getTitle());
        Optional.ofNullable(sendMailInput.getUserRequestName()).ifPresent(value -> mailParameters.put(placeholders().userName(), value));
        Optional.ofNullable(sendMailInput.getUserRequestSurname()).ifPresent(value -> mailParameters.put(placeholders().userSurname(), value));
        mailParameters.put(placeholders().rejectTokenName(), placeholders().rejectTokenPlaceholder() + onboardingId);
        mailParameters.put(placeholders().confirmTokenName(), confirmTokenUrl + onboardingId);
        mailParameters.put(placeholders().institutionDescription(), sendMailInput.getInstitutionName());
        Optional.ofNullable(sendMailInput.getManagerName()).ifPresent(value -> mailParameters.put(placeholders().managerName(), value));
        Optional.ofNullable(sendMailInput.getManagerSurname()).ifPresent(value -> mailParameters.put(placeholders().managerSurname(), value));
        Optional.ofNullable(sendMailInput.getPreviousManagerName()).ifPresent(value -> mailParameters.put(placeholders().previousManagerName(), value));
        Optional.ofNullable(sendMailInput.getPreviousManagerSurname()).ifPresent(value -> mailParameters.put(placeholders().previousManagerSurname(), value));
        mailParameters.put(placeholders().expirationDate(), expirationDate);

        String templatePath = getTemplateMailPath(
                sendMailInput.getProduct(),
                onboardingWorkflow.getEmailRegistrationPath(paths()),
                onboarding,
                OnboardingStatus.REQUEST);
        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.REGISTRATION_CONTRACT)
                .destinationMails(List.of(onboarding.getInstitution().getDigitalAddress()))
                .templatePath(templatePath)
                .mailParameters(mailParameters)
                .prefixSubject(sendMailInput.getProduct().getTitle())
                .build());

    }

    @Override
    public void sendMailRegistrationForContract(SendMailInput sendMailInput, String expirationDate, OnboardingWorkflow onboardingWorkflow) {
        final String confirmTokenUrl = onboardingWorkflow.getConfirmTokenUrl(placeholders());
        sendMailRegistrationForContractWithResolvedTemplate(sendMailInput, confirmTokenUrl, expirationDate, onboardingWorkflow);
    }

    @Override
    public void sendMailRegistrationForContractAggregator(String onboardingId, String destination, String name, String username, String productName, String expirationDate) {

        // Prepare data for email
        Map<String, String> mailParameters = new HashMap<>();
        mailParameters.put(placeholders().productName(), productName);
        Optional.ofNullable(name).ifPresent(value -> mailParameters.put(placeholders().userName(), value));
        Optional.ofNullable(username).ifPresent(value -> mailParameters.put(placeholders().userSurname(), value));
        mailParameters.put(placeholders().rejectTokenName(), placeholders().rejectTokenPlaceholder() + onboardingId);
        mailParameters.put(placeholders().confirmTokenName(), placeholders().confirmTokenPlaceholder() + onboardingId);
        mailParameters.put(placeholders().expirationDate(), expirationDate);

        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.REGISTRATION_AGGREGATOR)
                .destinationMails(List.of(destination))
                .templatePath(paths().registrationAggregatorPath())
                .mailParameters(mailParameters)
                .prefixSubject(productName)
                .build());
    }

    @Override
    public void sendMailRegistrationForContract(String onboardingId, String destination, String name, String username, String productName, String institutionName, String expirationDate, OnboardingWorkflow onboardingWorkflow) {
        String templatePath = onboardingWorkflow.getEmailRegistrationPath(paths());
        String confirmTokenUrl = onboardingWorkflow.getConfirmTokenUrl(placeholders());
        sendMailRegistrationForContractWithResolvedTemplate(onboardingId, destination, name, username, productName, institutionName, templatePath, confirmTokenUrl, expirationDate);
    }

    @Override
    public void sendCompletedEmail(List<String> destinationMails, ProductResponse product, OnboardingWorkflow onboardingWorkflow) {
        Onboarding onboarding = onboardingWorkflow.getOnboarding();
        String templatePath = getTemplateMailPath(
                product,
                onboardingWorkflow.getEmailCompletionPath(paths()),
                onboarding,
                OnboardingStatus.COMPLETED);

        Map<String, String> mailParameter = new HashMap<>();
        mailParameter.put(placeholders().businessName(), onboarding.getInstitution().getDescription());
        mailParameter.put(placeholders().completeProductName(), product.getTitle());
        mailParameter.put(placeholders().completeSelfcareName(), placeholders().completeSelfcarePlaceholder());

        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.COMPLETED)
                .destinationMails(destinationMails)
                .templatePath(templatePath)
                .mailParameters(mailParameter)
                .prefixSubject(product.getTitle())
                .fileMailData(retrieveFileMetadataPagopaLogo())
                .build());
    }

    @Override
    public void sendDeletedEmail(List<String> destinationMails, ProductResponse product, Onboarding onboarding) {
        String templatePath = getTemplateMailPath(product, paths().deletePath(), onboarding, OnboardingStatus.DELETED);
        Map<String, String> mailParameter = new HashMap<>();
        mailParameter.put(placeholders().completeProductName(), product.getTitle());
        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.DELETED)
                .destinationMails(destinationMails)
                .templatePath(templatePath)
                .mailParameters(mailParameter)
                .prefixSubject(product.getTitle())
                .fileMailData(retrieveFileMetadataPagopaLogo())
                .build());

    }

    @Override
    public void sendMailRejection(List<String> destinationMails, ProductResponse product, Onboarding onboarding) {
        String templatePath = getTemplateMailPath(product, paths().rejectPath(), onboarding, OnboardingStatus.REJECTED);
        Map<String, String> mailParameter = new HashMap<>();
        mailParameter.put(placeholders().completeProductName(), product.getTitle());
        mailParameter.put(placeholders().reasonForReject(), onboarding.getReasonForReject());
        mailParameter.put(placeholders().rejectOnboardingUrlPlaceholder(), placeholders().rejectOnboardingUrlValue() + product.getProductId());
        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.REJECTION)
                .destinationMails(destinationMails)
                .templatePath(templatePath)
                .mailParameters(mailParameter)
                .prefixSubject(product.getTitle())
                .fileMailData(retrieveFileMetadataPagopaLogo())
                .build());
    }

    @Override
    public void sendCompletedEmailAggregate(String institutionName, List<String> destinationMails) {

        Map<String, String> mailParameter = new HashMap<>();
        mailParameter.put(placeholders().institutionDescription(), institutionName);
        mailParameter.put(placeholders().completeSelfcareName(), placeholders().completeSelfcarePlaceholder());

        sendMail(NotificationMailRequest.builder()
                .type(NotificationMailType.COMPLETED_AGGREGATE)
                .destinationMails(destinationMails)
                .templatePath(paths().completePathAggregate())
                .mailParameters(mailParameter)
                .prefixSubject(null)
                .fileMailData(retrieveFileMetadataPagopaLogo())
                .build());
    }

    private FileMailData retrieveFileMetadataPagopaLogo() {
        FileMailData fileMailData = null;
        Optional<File> optFileLogo = contractService.getLogoFile();
        if (optFileLogo.isPresent()) {
            fileMailData = new FileMailData();
            fileMailData.setContentType("image/png");
            fileMailData.setData(optFileLogo.map(File::toPath)
                    .map(path -> {
                        try {
                            return Files.readAllBytes(path);
                        } catch (IOException e) {
                            throw new GenericOnboardingException(e.getMessage(), e);
                        }
                    })
                    .orElse(null));
            fileMailData.setName(PAGOPA_LOGO_FILENAME);
        }
        return fileMailData;
    }

    private static void send(TenantMailSettings.MailSettings settings, Mail mail) {
        if (settings.emailServiceAvailable()) {
            try {
                settings.mailer().send(mail);
            } catch (RuntimeException e) {
                if (isRefused(e)) {
                    throw e;
                }
                throw new UncertainMailDeliveryException(ERROR_DURING_SEND_MAIL.getMessage(), e);
            }
        }
    }

    /** True when the message certainly did not leave: no connection, or an SMTP error reply. */
    private static boolean isRefused(Throwable failure) {
        return ExceptionUtils.getThrowableList(failure).stream()
                .anyMatch(cause -> cause instanceof SMTPException
                        || cause instanceof ConnectException
                        || cause instanceof UnknownHostException
                        || cause instanceof SSLHandshakeException);
    }



    @Override
    public void sendTestEmail() {
        try {
            TenantMailSettings.MailSettings settings = mailSettings.current();
            String senderMail = settings.sender();
            log.info("Sending test email to {}", senderMail);
            String html = "TEST EMAIL";
            Mail mail = Mail
                    .withHtml(senderMail, html, html)
                    .setFrom(senderMail);

            send(settings, mail);
            log.info("End of sending test email to {}", senderMail);
        } catch (Exception e) {
            log.error(String.format(FORMAT_STRING_MSG, ERROR_DURING_SEND_MAIL, e.getMessage()));
            throw new GenericOnboardingException(ERROR_DURING_SEND_MAIL.getMessage());
        }
    }

    private String getTemplateMailPath(ProductResponse product, String defaultTemplatePath, Onboarding onboarding, OnboardingStatus templateStatus) {
        log.info("Retrieving emailTemplate given institutionType {}, workflowType: {}, status: {}",
                onboarding.getInstitution().getInstitutionType().name(),
                onboarding.getWorkflowType().name(),
                templateStatus.name());
        logEmailTemplatesMap(product);
        Optional<EmailTemplateConfig> emailTemplateOpt = ProductConfigUtils.emailTemplate(
                product,
                onboarding.getInstitution().getInstitutionType().name(),
                onboarding.getWorkflowType().name(),
                templateStatus.name());
        if (emailTemplateOpt.isPresent()) {
            String emailTemplatePath = emailTemplateOpt.get().getPath();
            log.debug("Using custom email template path: {}", emailTemplatePath);
            return emailTemplatePath;
        } else {
            log.debug("Using default email template from config: {}", defaultTemplatePath);
            return defaultTemplatePath;
        }
    }

    private static void logEmailTemplatesMap(ProductResponse product) {
        List<EmailTemplateConfig> templates = product.getEmailTemplates();
        if (templates == null) {
            log.info("Email templates are null for product {}", product.getProductId());
            return;
        }
        templates.forEach(template -> log.info(
                "Email template entry institutionType {} workflowType {} status {} path {} version {}",
                template.getInstitutionType(), template.getType(), template.getStatus(), template.getPath(), template.getVersion()));
    }
}
