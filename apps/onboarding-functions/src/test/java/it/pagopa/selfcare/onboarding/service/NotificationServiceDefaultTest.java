package it.pagopa.selfcare.onboarding.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.mailer.Mail;
import io.quarkus.mailer.Mailer;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.ext.mail.SMTPException;
import it.pagopa.selfcare.azurestorage.AzureBlobClient;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.config.MailTemplatePathConfig;
import it.pagopa.selfcare.onboarding.config.MailTemplatePlaceholdersConfig;
import it.pagopa.selfcare.onboarding.config.TenantMailSettings;
import it.pagopa.selfcare.onboarding.dto.SendMailInput;
import it.pagopa.selfcare.onboarding.entity.*;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.UncertainMailDeliveryException;
import it.pagopa.selfcare.onboarding.service.impl.NotificationServiceImpl;
import it.pagopa.selfcare.onboarding.storage.ContractBlobClientProvider;

import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.openapi.quarkus.product_json.model.EmailTemplateConfig;
import org.openapi.quarkus.product_json.model.ProductResponse;

import java.io.File;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@QuarkusTest
class NotificationServiceDefaultTest {

    @InjectMock
    ContractBlobClientProvider contractBlobClientProvider;
    AzureBlobClient azureBlobClient;
    @InjectMock
    ContractService contractService;
    @Inject
    MailTemplatePlaceholdersConfig templatePlaceholdersConfig;
    @Inject
    MailTemplatePathConfig templatePathConfig;
    @Inject
    ObjectMapper objectMapper;
    Mailer mailer;
    NotificationServiceImpl notificationService;

    final String notificationAdminMail = "adminAddress";

    @BeforeEach
    void startup() {
        mailer = mock(Mailer.class);
        azureBlobClient = mock(AzureBlobClient.class);
        when(contractBlobClientProvider.forCurrentTenant()).thenReturn(azureBlobClient);
        TenantMailSettings mailSettings = mock(TenantMailSettings.class);
        when(mailSettings.current()).thenReturn(new TenantMailSettings.MailSettings(
                mailer, "senderMail", notificationAdminMail, true, false, false, templatePathConfig, templatePlaceholdersConfig));
        this.notificationService = new NotificationServiceImpl(mailSettings,
                contractBlobClientProvider, objectMapper, contractService, false, "destinationMailTestAddress");
    }

    @Test
    void sendMailRegistrationWithContract() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";

        final String onboardingId = "onboardingId";
        final String destination = "test@test.it";
        final String productName = "productName";

        Onboarding onboarding = new Onboarding();
        onboarding.setId(onboardingId);
        onboarding.setProductId("prod-id");
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
        onboarding.setStatus(OnboardingStatus.PENDING);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        when(azureBlobClient.getFileAsText(templatePathConfig.registrationPath()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailRegistrationForContract(onboardingId, destination,"","", productName, "description", "30", onboardingWorkflow);

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendMailRegistrationWithContractAggregator() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";

        final String onboardingId = "onboardingId";
        final String destination = "test@test.it";
        final String productName = "productName";

        when(azureBlobClient.getFileAsText(templatePathConfig.registrationAggregatorPath()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailRegistrationForContractAggregator(onboardingId, destination,"","", productName, "30");

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendMailRegistrationWithContract_shouldThrowException() {
        final String onboardingId = "onboardingId";
        assertThrows(RuntimeException.class, () -> notificationService.sendMailRegistrationForContract(onboardingId,  "example@pagopa.it","mario","rossi","prod-example", "", "30", null));
    }

    @Test
    void sendMailRegistrationWithContractAggregator_shouldThrowException() {
        final String onboardingId = "onboardingId";
        assertThrows(RuntimeException.class, () -> notificationService.sendMailRegistrationForContractAggregator(onboardingId,  "example@pagopa.it","mario","rossi","prod-example", "30"));
    }

    static Stream<Throwable> refusedMails() {
        return Stream.of(
                new SMTPException("refused", 550, List.of("550 refused"), true),
                new ConnectException("refused"),
                new UnknownHostException("smtp"));
    }

    @ParameterizedTest
    @MethodSource("refusedMails")
    void sendMail_aRefusedMessageCanBeSentAgain(Throwable cause) {
        assertEquals(GenericOnboardingException.class, failureOfTheMailServer(cause).getClass());
    }

    @Test
    void sendMail_theOutcomeIsNotKnownWithoutTheReplyOfTheServer() {
        assertEquals(UncertainMailDeliveryException.class,
                failureOfTheMailServer(new TimeoutException()).getClass());
    }

    private GenericOnboardingException failureOfTheMailServer(Throwable cause) {
        when(azureBlobClient.getFileAsText(any()))
                .thenReturn("{\"subject\":\"example\",\"body\":\"example\"}");
        Mockito.doThrow(new CompletionException(cause)).when(mailer).send(any());
        return assertThrows(GenericOnboardingException.class,
                () -> notificationService.sendMailRegistration("onboardingId", "test@test.it", "", "", "", "30"));
    }

    @Test
    void sendMailRegistration() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";

        final String onboardingId = "onboardingId";
        final String destination = "test@test.it";

        when(azureBlobClient.getFileAsText(templatePathConfig.registrationRequestPath()))
                .thenReturn(mailTemplate);

        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailRegistration(onboardingId, destination,"","","", "30");

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendCompletedEmail() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String destination = "test@test.it";
        ProductResponse product = new ProductResponse();
        product.setTitle("productName");
        product.setProductId("prod-id");

        final File file = new File(Objects.requireNonNull(getClass().getClassLoader().getResource("application.properties")).getFile());

        when(contractService.getLogoFile()).thenReturn(Optional.of(file));

        when(azureBlobClient.getFileAsText(anyString()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PT);
        Onboarding onboarding = new Onboarding();
        onboarding.setProductId("prod-id");
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
        onboarding.setStatus(OnboardingStatus.PENDING);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        notificationService.sendCompletedEmail(List.of(destination), product, onboardingWorkflow);

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendCompletedEmailRecoveringTemplateFromProduct() {
        // Arrange
        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String destination = "test@test.it";

        // Mock EmailTemplate
        EmailTemplateConfig emailTemplate = new EmailTemplateConfig();
        emailTemplate.setPath(mailTemplate);
        emailTemplate.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.PA);
        emailTemplate.setType(org.openapi.quarkus.product_json.model.WorkflowType.IMPORT);
        emailTemplate.setStatus(org.openapi.quarkus.product_json.model.OnboardingStatus.COMPLETED);
        ProductResponse product = new ProductResponse();
        product.setTitle("productName");
        product.setEmailTemplates(List.of(emailTemplate));

        // Mock file
        final File file = new File(Objects.requireNonNull(getClass().getClassLoader().getResource("application.properties")).getFile());
        when(contractService.getLogoFile()).thenReturn(Optional.of(file));

        // Mock mail template loading
        when(azureBlobClient.getFileAsText(anyString())).thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        // Mock onboarding workflow
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        Onboarding onboarding = new Onboarding();
        onboarding.setProductId("prod-id");
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.IMPORT);
        onboarding.setStatus(OnboardingStatus.PENDING);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        // Act
        notificationService.sendCompletedEmail(List.of(destination), product, onboardingWorkflow);

        // Assert
        Mockito.verify(azureBlobClient, Mockito.times(1)).getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1)).send(mailArgumentCaptor.capture());

        Mail capturedMail = mailArgumentCaptor.getValue();
        assertEquals(destination, capturedMail.getTo().get(0));
    }

    @Test
    void sendTspConfirmationCompletedEmailUsesDefaultTemplate() {
        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String defaultTemplatePath = "templates/tsp/default-completed.html";
        final String destination = "test@test.it";

        EmailTemplateConfig emailTemplate = new EmailTemplateConfig();
        emailTemplate.setPath(defaultTemplatePath);
        emailTemplate.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.DEFAULT);
        emailTemplate.setType(org.openapi.quarkus.product_json.model.WorkflowType.CONFIRMATION);
        emailTemplate.setStatus(org.openapi.quarkus.product_json.model.OnboardingStatus.COMPLETED);
        ProductResponse product = new ProductResponse();
        product.setTitle("productName");
        product.setProductId("prod-rtp");
        product.setEmailTemplates(List.of(emailTemplate));

        final File file = new File(Objects.requireNonNull(getClass().getClassLoader().getResource("application.properties")).getFile());
        when(contractService.getLogoFile()).thenReturn(Optional.of(file));
        when(azureBlobClient.getFileAsText(defaultTemplatePath)).thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.TSP);
        institution.setDescription("TSP institution");
        Onboarding onboarding = new Onboarding();
        onboarding.setProductId("prod-rtp");
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.CONFIRMATION);
        OnboardingWorkflow onboardingWorkflow =
                new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        notificationService.sendCompletedEmail(List.of(destination), product, onboardingWorkflow);

        Mockito.verify(azureBlobClient).getFileAsText(defaultTemplatePath);
        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer).send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendMailRejection() {
        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";

        final String destination = "test@test.it";
        ProductResponse product = new ProductResponse();
        product.setTitle("productName");
        product.setProductId("prod-id");
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        Onboarding onboarding = new Onboarding();
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.IMPORT);
        onboarding.setStatus(OnboardingStatus.PENDING);
        onboarding.setReasonForReject("string");

        final File file = new File(Objects.requireNonNull(getClass().getClassLoader().getResource("application.properties")).getFile());

        when(contractService.getLogoFile()).thenReturn(Optional.of(file));

        when(azureBlobClient.getFileAsText(templatePathConfig.rejectPath()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailRejection(List.of(destination), product, onboarding);

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendCompletedEmailAggregate() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String institutionName = "institutionName";
        final String destination = "test@test.it";

        final File file = new File(Objects.requireNonNull(getClass().getClassLoader().getResource("application.properties")).getFile());

        when(contractService.getLogoFile()).thenReturn(Optional.of(file));

        when(azureBlobClient.getFileAsText(templatePathConfig.completePathAggregate()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendCompletedEmailAggregate(institutionName, List.of(destination));

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }


    @Test
    void sendMailRegistrationApprove() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String institutionName = "institutionName";

        when(azureBlobClient.getFileAsText(templatePathConfig.registrationApprovePath()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailRegistrationApprove(institutionName, "name","username","product","token");

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(notificationAdminMail, mailArgumentCaptor.getValue().getTo().get(0));
    }


    @Test
    void sendMailOnboardingApprove() {

        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String institutionName = "institutionName";

        when(azureBlobClient.getFileAsText(templatePathConfig.onboardingApprovePath()))
                .thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        notificationService.sendMailOnboardingApprove(institutionName, "name","username","product","token");

        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(notificationAdminMail, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendMailRegistrationForContractTest() {
        // given
        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";

        final String onboardingId = "onboardingId";
        final String destination = "test@test.it";
        Onboarding onboarding = new Onboarding();
        onboarding.setId(onboardingId);
        onboarding.setProductId("prod-id");
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        onboarding.setInstitution(institution);
        onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
        onboarding.setStatus(OnboardingStatus.PENDING);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        when(azureBlobClient.getFileAsText(any()))
                .thenReturn(mailTemplate);

        Mockito.doNothing().when(mailer).send(any());
        // when
        notificationService.sendMailRegistrationForContract(onboardingId, destination, "name", "surname", "prod", "desc", "30", onboardingWorkflow);

        // then
        Mockito.verify(azureBlobClient, Mockito.times(1))
                .getFileAsText(any());

        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1))
                .send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void sendMailRegistrationForContractWithSendMailInput() {
        // given
        final String mailTemplate = "{\"subject\":\"example\",\"body\":\"example\"}";
        final String destination = "test@test.it";

        ProductResponse product = new ProductResponse();
        product.setTitle("prod");
        product.setProductId("prod-id");

        SendMailInput sendMailInput = new SendMailInput();
        sendMailInput.setProduct(product);
        sendMailInput.setUserRequestName("name");
        sendMailInput.setUserRequestSurname("surname");
        sendMailInput.setInstitutionName("desc");

        Onboarding onboarding = new Onboarding();
        onboarding.setId("onboardingId");
        onboarding.setProductId("prod-id");
        onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
        onboarding.setStatus(OnboardingStatus.PENDING);
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PA);
        institution.setDigitalAddress(destination);
        onboarding.setInstitution(institution);
        OnboardingWorkflow onboardingWorkflow = new OnboardingWorkflowInstitution(onboarding, OnboardingWorkflowType.INSTITUTION.name());

        when(azureBlobClient.getFileAsText(any())).thenReturn(mailTemplate);
        Mockito.doNothing().when(mailer).send(any());

        // when
        notificationService.sendMailRegistrationForContract(sendMailInput, "30", onboardingWorkflow);

        // then
        Mockito.verify(azureBlobClient, Mockito.times(1)).getFileAsText(any());
        ArgumentCaptor<Mail> mailArgumentCaptor = ArgumentCaptor.forClass(Mail.class);
        Mockito.verify(mailer, Mockito.times(1)).send(mailArgumentCaptor.capture());
        assertEquals(destination, mailArgumentCaptor.getValue().getTo().get(0));
    }

    @Test
    void rejectOnboardingUrlShouldReturnConfiguredValue() {
        // given
        String expectedRejectUrl = templatePlaceholdersConfig.rejectOnboardingUrlValue();

        // when
        String actualRejectUrl = notificationService.rejectOnboardingUrl();

        // then
        assertEquals(expectedRejectUrl, actualRejectUrl);
    }

}
