package it.pagopa.selfcare.onboarding.functions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.microsoft.azure.functions.ExecutionContext;
import com.microsoft.azure.functions.HttpRequestMessage;
import com.microsoft.azure.functions.HttpResponseMessage;
import com.microsoft.azure.functions.HttpStatus;
import com.microsoft.durabletask.DurableTaskClient;
import com.microsoft.durabletask.Task;
import com.microsoft.durabletask.TaskOrchestrationContext;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.HttpResponseMessageMock;
import it.pagopa.selfcare.onboarding.dto.NotificationCountResult;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.dto.ResendNotificationsFilters;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.DatabaseThrottledException;
import it.pagopa.selfcare.onboarding.exception.NotificationException;
import it.pagopa.selfcare.onboarding.service.NotificationEventResenderService;
import it.pagopa.selfcare.onboarding.service.NotificationEventService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.TelemetryService;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.CallerIdentity;
import it.pagopa.selfcare.onboarding.service.HttpAuthorization;
import it.pagopa.selfcare.onboarding.service.HttpJwtValidator;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;

import java.util.*;
import java.util.logging.Logger;

import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.RESEND_NOTIFICATIONS_ACTIVITY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;


/**
 * Unit test for Notification Function class.
 */
@QuarkusTest
public class NotificationFunctionsTest {

    @Inject
    NotificationFunctions function;

    @InjectMock
    OnboardingService onboardingService;

    @InjectMock
    NotificationEventService notificationEventService;

    @InjectMock
    NotificationEventResenderService notificationEventResenderService;

    @InjectMock
    TelemetryService telemetryService;

    @InjectMock
    CompletionService completionService;

    @InjectMock
    HttpJwtValidator httpJwtValidator;

    @BeforeEach
    void allowAuthenticatedRequests() {
        when(httpJwtValidator.authenticate(any(), any(), org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(
                HttpAuthorization.authorized(
                    new CallerIdentity("requester-id", "SPID", null, null, null, null, null)));
    }


    final String onboardinString = "{\"onboardingId\":\"onboardingId\",\"tenantId\":\"AR\"}";

    static ExecutionContext executionContext;

    static {
        executionContext = mock(ExecutionContext.class);
        when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    }

    @Test
    public void sendNotificationTrigger() {
        // Setup
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

        final Optional<String> queryBody = Optional.of(onboardinString);
        doReturn(queryBody).when(req).getBody();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        // Invoke
        HttpResponseMessage responseMessage = function.sendNotification(req, context);

        // Verify
        Mockito.verify(notificationEventService, times(1))
                .send(any(), any(), any());
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());

    }

    @ParameterizedTest
    @ValueSource(strings = {"x-tenant-id", "X-TeNaNt-Id"})
    public void sendNotificationTriggerAcceptsTenantHeaderCaseInsensitively(String headerName) {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Optional.of(onboardinString)).when(req).getBody();
        doReturn(Map.of(headerName, "AR")).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = function.sendNotification(req, context);

        Mockito.verify(notificationEventService, times(1)).send(any(), any(), any());
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());
    }

    @Test
    public void sendNotificationTriggerMissingTenantHeader() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Optional.of(onboardinString)).when(req).getBody();
        doReturn(Map.of()).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = function.sendNotification(req, context);

        Mockito.verify(notificationEventService, never()).send(any(), any(), any());
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        assertEquals("Invalid tenant context", responseMessage.getBody());
    }

    @Test
    public void sendNotificationTriggerInheritsHeaderTenantWhenPayloadHasNone() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Optional.of("{\"onboardingId\":\"onboardingId\"}")).when(req).getBody();
        doReturn(Map.of("X-Tenant-Id", "ar")).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = function.sendNotification(req, context);

        ArgumentCaptor<Onboarding> onboardingCaptor = ArgumentCaptor.forClass(Onboarding.class);
        Mockito.verify(notificationEventService, times(1)).send(any(), onboardingCaptor.capture(), any());
        assertEquals("AR", onboardingCaptor.getValue().getTenantId());
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());
    }

    @Test
    public void sendNotificationTriggerRejectsPayloadTenantDifferentFromHeader() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Optional.of("{\"onboardingId\":\"onboardingId\",\"tenantId\":\"PNPG\"}")).when(req).getBody();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = function.sendNotification(req, context);

        Mockito.verify(notificationEventService, never()).send(any(), any(), any());
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        assertEquals("Invalid tenant context", responseMessage.getBody());
    }

    @Test
    public void resendNotificationTriggerRejectsOnboardingTenantDifferentFromHeader() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final String onboardingId = "onboardingId";
        doReturn(Map.of("onboardingId", onboardingId)).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        Onboarding onboarding = new Onboarding();
        onboarding.setTenantId("PNPG");
        when(onboardingService.getOnboarding(onboardingId)).thenReturn(Optional.of(onboarding));

        HttpResponseMessage responseMessage = function.resendNotification(req, context);

        Mockito.verify(notificationEventService, never()).send(any(), any(), any());
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        assertEquals("Invalid tenant context", responseMessage.getBody());
    }

    @Test
    public void resendNotificationTriggerLowercaseTenantHeader() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final String onboardingId = "onboardingId";
        doReturn(Map.of("onboardingId", onboardingId)).when(req).getQueryParameters();
        doReturn(Map.of("x-tenant-id", "AR")).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        Onboarding onboarding = new Onboarding();
        onboarding.setTenantId("AR");
        when(onboardingService.getOnboarding(onboardingId)).thenReturn(Optional.of(onboarding));

        HttpResponseMessage responseMessage = function.resendNotification(req, context);

        Mockito.verify(notificationEventService, times(1)).send(any(), any(), any());
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());
    }

    @Test
    public void resendNotificationTrigger() {
        // Setup
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

        final Map<String, String> queryParams = new HashMap<>();
        final String onboardingId = "onboardingId";
        queryParams.put("onboardingId", onboardingId);
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        Onboarding onboarding = new Onboarding();
        onboarding.setTenantId("AR");
        when(onboardingService.getOnboarding(onboardingId)).thenReturn(Optional.of(onboarding));

        // Invoke
        HttpResponseMessage responseMessage = function.resendNotification(req, context);

        // Verify
        Mockito.verify(notificationEventService, times(1))
                .send(any(), any(), any());
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());

    }

    @Test
    public void resendNotificationNullOnboardingId() {
        // Setup
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

        final Map<String, String> queryParams = new HashMap<>();
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        // Invoke
        HttpResponseMessage responseMessage = function.resendNotification(req, context);
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());

    }

    @Test
    public void resendNotificationOnboardingNotFound() {
        // Setup
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

        final Map<String, String> queryParams = new HashMap<>();
        final String onboardingId = "onboardingId";
        queryParams.put("onboardingId", onboardingId);
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        when(onboardingService.getOnboarding(onboardingId)).thenReturn(Optional.empty());

        // Invoke
        HttpResponseMessage responseMessage = function.resendNotification(req, context);
        assertEquals(HttpStatus.NOT_FOUND.value(), responseMessage.getStatusCode());

    }

    @Test
    public void resendNotificationMissingTenantDoesNotReadOnboarding() {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

        doReturn(new HashMap<>(Map.of("onboardingId", "onboardingId"))).when(req).getQueryParameters();
        doReturn(Map.of()).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = function.resendNotification(req, context);

        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        verify(onboardingService, never()).getOnboarding(any());
    }

    @Test
    public void sendNotificationTriggerError() {
        // Setup
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final String malformedOnboarding = "{\"onboardingId\":\"onboardingId\"";
        final Optional<String> queryBody = Optional.of(malformedOnboarding);
        doReturn(queryBody).when(req).getBody();
        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));
        // Invoke
        HttpResponseMessage responseMessage = function.sendNotification(req, context);
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());

    }

    @Test
    public void countOnboardingShouldReturnOkWhenEmptyList() {
        // Given
        final String from = "2021-01-01";
        final String to = "2021-12-31";
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("productId", null);
        queryParams.put("from", from);
        queryParams.put("to", to);
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        when(onboardingService.countNotifications(null, from, to, context)).thenReturn(new ArrayList<>());

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        // When
        HttpResponseMessage responseMessage = function.countNotifications(req, context);

        // Then
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());
        verify(onboardingService, times(1)).countNotifications(null, from, to, context);
    }


    @Test
    public void countOnboardingShouldReturnOkWithCorrectBodyWhenServiceReturnsData() {
        // Given
        final String productId = "productId";
        final String from = "2021-01-01";
        final String to = "2021-12-31";
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("productId", productId);
        queryParams.put("from", from);
        queryParams.put("to", to);
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(Map.of("X-Tenant-Id", "AR")).when(req).getHeaders();
        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        List<NotificationCountResult> expectedResults = List.of(new NotificationCountResult("product1", 1L));
        when(onboardingService.countNotifications(productId, from, to, context)).thenReturn(expectedResults);

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        // When
        HttpResponseMessage responseMessage = function.countNotifications(req, context);

        // Then
        assertEquals(HttpStatus.OK.value(), responseMessage.getStatusCode());
        assertEquals(expectedResults, responseMessage.getBody());
        verify(onboardingService, times(1)).countNotifications(productId, from, to, context);
    }

    private HttpResponseMessage callCountNotifications(String from, String to, ExecutionContext context) {
        return callCountNotifications(from, to, Map.of("X-Tenant-Id", "AR"), context);
    }

    private HttpResponseMessage callCountNotifications(String from, String to, Map<String, String> headers, ExecutionContext context) {
        @SuppressWarnings("unchecked") final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("from", from);
        queryParams.put("to", to);
        doReturn(queryParams).when(req).getQueryParameters();
        doReturn(headers).when(req).getHeaders();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));
        return function.countNotifications(req, context);
    }

    @ParameterizedTest
    @CsvSource({
        "not-a-date,2021-12-31",
        "2021-01-01,31/12/2021",
        "2021-12-31,2021-01-01"
    })
    public void countOnboardingShouldReturnBadRequestWhenRangeIsInvalid(String from, String to) {
        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        HttpResponseMessage responseMessage = callCountNotifications(from, to, context);

        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        verify(onboardingService, never()).countNotifications(any(), any(), any(), any());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "UNKNOWN")
    public void countOnboardingShouldReturnBadRequestWhenTenantIsMissingOrUnsupported(String tenant) {
        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        Map<String, String> headers = tenant == null ? Map.of() : Map.of("X-Tenant-Id", tenant);

        HttpResponseMessage responseMessage = callCountNotifications("2021-01-01", "2021-12-31", headers, context);

        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        verify(onboardingService, never()).countNotifications(any(), any(), any(), any());
    }

    @Test
    public void countOnboardingShouldReturnTooManyRequestsWhenDatabaseIsThrottled() {
        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        when(onboardingService.countNotifications(null, "2021-01-01", "2021-12-31", context))
            .thenThrow(new DatabaseThrottledException("throttled", 2500L, null));

        HttpResponseMessage responseMessage = callCountNotifications("2021-01-01", "2021-12-31", context);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS.value(), responseMessage.getStatusCode());
        assertEquals("3", responseMessage.getHeader("Retry-After"));
    }

    @Test
    void resendNotification_shouldCallOrchestratorAndTerminate() throws JsonProcessingException {
        // given
        final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Map.of("x-selfcare-uid", "requester-id", "X-Tenant-Id", "pnpg")).when(req).getHeaders();

        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("productId", "prod-pagoPa");
        queryParams.put("status", "COMPLETED");
        doReturn(queryParams).when(req).getQueryParameters();

        final Optional<String> queryBody = Optional.empty();
        doReturn(queryBody).when(req).getBody();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        final DurableClientContext durableContext = mock(DurableClientContext.class);
        final DurableTaskClient client = mock(DurableTaskClient.class);
        final String scheduleNewOrchestrationInstance = "scheduleNewOrchestrationInstance";
        doReturn(client).when(durableContext).getClient();
        doReturn(scheduleNewOrchestrationInstance)
                .when(client)
                .scheduleNewOrchestrationInstance(eq("NotificationsSender"), anyString());
        when(durableContext.createCheckStatusResponse(any(), any())).thenReturn(new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(HttpStatus.ACCEPTED).build());

        // when
        HttpResponseMessage responseMessage = function.resendNotifications(req, durableContext, context);

        // then
        verify(client).close();
        assertEquals(HttpStatus.ACCEPTED.value(), responseMessage.getStatusCode());
        ArgumentCaptor<Object> input = ArgumentCaptor.forClass(Object.class);
        verify(client).scheduleNewOrchestrationInstance(eq("NotificationsSender"), input.capture());
        Assertions.assertTrue(input.getValue().toString().contains("\"tenantId\":\"PNPG\""));
    }

    @Test
    void resendNotification_missingTenant_returnsBadRequest() throws JsonProcessingException {
        final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();
        doReturn(Map.of("productId", "prod-pagoPa")).when(req).getQueryParameters();
        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));
        final DurableClientContext durableContext = mock(DurableClientContext.class);

        HttpResponseMessage responseMessage = function.resendNotifications(req, durableContext, executionContext);

        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
        verifyNoInteractions(durableContext);
    }

    @Test
    void resendNotification_shouldThrowBadRequestWhenFieldStatusIsNotAllowed() throws JsonProcessingException {
        // given
        final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();

        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("productId", "prod-pagoPa");
        queryParams.put("status", "TEST");
        doReturn(queryParams).when(req).getQueryParameters();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        final DurableClientContext durableContext = mock(DurableClientContext.class);

        // when
        HttpResponseMessage responseMessage = function.resendNotifications(req, durableContext, context);

        // then
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    }

    @Test
    void resendNotification_shouldThrowBadRequestWhenFieldsDateHaveWrongFormat() throws JsonProcessingException {
        // given
        final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
        doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();

        final Map<String, String> queryParams = new HashMap<>();
        queryParams.put("productId", "prod-pagoPa");
        queryParams.put("from", "TEST");
        queryParams.put("to", "TEST");
        doReturn(queryParams).when(req).getQueryParameters();

        doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
            HttpStatus status = (HttpStatus) invocation.getArguments()[0];
            return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
        }).when(req).createResponseBuilder(any(HttpStatus.class));

        final ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();

        final DurableClientContext durableContext = mock(DurableClientContext.class);

        // when
        HttpResponseMessage responseMessage = function.resendNotifications(req, durableContext, context);

        // then
        assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    }

    @Test
    void notificationsSenderOrchestrator_invokeActivity() throws JsonProcessingException {
        TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
        String filtersString = "{\"productId\":\"prod-pagoPa\", \"status\":[\"COMPLETED\"]}";
        when(orchestrationContext.getInput(String.class)).thenReturn(filtersString);
        Task task = mock(Task.class);
        when(orchestrationContext.getInstanceId()).thenReturn("instanceId");
        String enrichedFiltersString = "{\"productId\":\"prod-pagoPa\",\"status\":[\"COMPLETED\"],\"notificationEventTraceId\":\"instanceId\"}";

        when(orchestrationContext.callActivity(RESEND_NOTIFICATIONS_ACTIVITY, enrichedFiltersString, String.class)).thenReturn(task);
        when(task.await()).thenReturn(null);
        function.notificationsSenderOrchestrator(orchestrationContext, executionContext);

        Mockito.verify(orchestrationContext, times(1))
                .callActivity(RESEND_NOTIFICATIONS_ACTIVITY, enrichedFiltersString, String.class);
    }

    @Test
    void resendNotificationsActivity_shouldResendNotificationsAndReturnNullFiltersIfThereArentMoreOnboardings() throws JsonProcessingException {
        ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        String filtersString = "{\"productId\":\"prod-pagopa\", \"status\":[\"COMPLETED\"], \"tenantId\":\"PNPG\"}";

        List<String> tenants = new ArrayList<>();
        when(notificationEventResenderService.resendNotifications(any(), any())).thenAnswer(invocation -> {
            tenants.add(TenantContext.currentTenant());
            return null;
        });

        String nextFilter = function.resendNotificationsActivity(filtersString, context);

        ArgumentCaptor<ResendNotificationsFilters> filtersStringCaptor = ArgumentCaptor.forClass(ResendNotificationsFilters.class);
        Mockito.verify(notificationEventResenderService, times(1))
                .resendNotifications(filtersStringCaptor.capture(), any());
        assertEquals("prod-pagopa", filtersStringCaptor.getValue().getProductId());
        assertNull(nextFilter);
        assertEquals(List.of("PNPG"), tenants);
        assertNull(TenantContext.currentTenant());
    }

    @Test
    void resendNotificationsActivity_failsParsingFilters() {
        ExecutionContext context = mock(ExecutionContext.class);
        doReturn(Logger.getGlobal()).when(context).getLogger();
        String filtersString = "{\"productId\":\"prod-pagopa\", \"status\":\"[COMPLETED]\"}";


        Assertions.assertThrows(NotificationException.class, () -> function.resendNotificationsActivity(filtersString, context));

        Mockito.verifyNoInteractions(notificationEventResenderService);
    }

    @Test
    void sendMailCompletion_shouldTrackTelemetryAndSendDeletedEmail() throws JsonProcessingException {
        ExecutionContext context = mock(ExecutionContext.class);
        String onboardingId = "onboardingId";
        List<String> tenants = new ArrayList<>();
        doAnswer(invocation -> tenants.add(TenantContext.currentTenant()))
                .when(completionService).sendDeletedEmail(onboardingId);

        function.sendMailCompletion("{\"value\":\"onboardingId\",\"tenantId\":\"PNPG\"}", context);

        verify(telemetryService, times(1)).trackFunction(any(), any(), any(), any());
        verify(completionService, times(1)).sendDeletedEmail(onboardingId);
        assertEquals(List.of("PNPG"), tenants);
    }
}
