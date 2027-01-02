package it.pagopa.selfcare.onboarding.functions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.applicationinsights.telemetry.SeverityLevel;
import com.microsoft.azure.functions.ExecutionContext;
import com.microsoft.azure.functions.HttpRequestMessage;
import com.microsoft.azure.functions.HttpResponseMessage;
import com.microsoft.azure.functions.HttpStatus;
import com.microsoft.durabletask.DurableTaskClient;
import com.microsoft.durabletask.DataConverter;
import com.microsoft.durabletask.FailureDetails;
import com.microsoft.durabletask.OrchestrationMetadata;
import com.microsoft.durabletask.RetryContext;
import com.microsoft.durabletask.Task;
import com.microsoft.durabletask.TaskFailedException;
import com.microsoft.durabletask.TaskOrchestrationContext;
import com.microsoft.durabletask.TaskOptions;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import com.microsoft.durabletask.implementation.protobuf.OrchestratorService.OrchestrationState;
import com.microsoft.durabletask.implementation.protobuf.OrchestratorService.OrchestrationStatus;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.HttpResponseMessageMock;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionGetEmailRequest;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionSendEmail;
import it.pagopa.selfcare.onboarding.dto.AttachmentTemplate;
import it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput;
import it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput;
import it.pagopa.selfcare.onboarding.dto.UserMail;
import it.pagopa.selfcare.onboarding.entity.*;
import it.pagopa.selfcare.onboarding.config.RetryPolicyConfig;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.ContractService;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.service.TelemetryService;
import it.pagopa.selfcare.onboarding.service.UserService;
import it.pagopa.selfcare.onboarding.service.CallerIdentity;
import it.pagopa.selfcare.onboarding.service.HttpAuthorization;
import it.pagopa.selfcare.onboarding.service.HttpJwtValidator;
import it.pagopa.selfcare.onboarding.utils.Utils;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.openapi.quarkus.core_json.model.DelegationResponse;
import org.openapi.quarkus.document_json.api.DocumentContentControllerApi;
import org.openapi.quarkus.product_json.model.ContractTemplateConfig;
import org.openapi.quarkus.product_json.model.ContractType;
import org.openapi.quarkus.product_json.model.ManagingInstitution;
import org.openapi.quarkus.product_json.model.OnboardingType;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeoutException;
import java.util.logging.Logger;

import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Unit test for Function class. */
@QuarkusTest
class OnboardingFunctionsTest {

  @Inject OnboardingFunctions function;

  @InjectMock OnboardingService service;

  @InjectMock CompletionService completionService;

  @InjectMock ContractService contractService;

  @InjectMock ProductService productService;

  @InjectMock TelemetryService telemetryService;

  @InjectMock DocumentService documentService;

  @InjectMock UserService userService;

  @InjectMock HttpJwtValidator httpJwtValidator;

  @Inject ObjectMapper objectMapper;

  @BeforeEach
  void allowAuthenticatedRequests() {
    when(httpJwtValidator.authenticate(any(), any(), org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            HttpAuthorization.authorized(
                new CallerIdentity("requester-id", "SPID", null, null, null, null, null)));
  }

  final String onboardingStringBase = "{\"id\":\"onboardingId\", \"tenantId\":\"AR\", \"productId\":\"prod-test\"}";

  final String onboardingWorkflowString =
          "{\"type\":\"INSTITUTION\",\"onboarding\":{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"FOR_APPROVE\",\"institution\":null,\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null}}";

  final String onboardingString =
          "{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"FOR_APPROVE\",\"institution\":null,\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null}";

  final String onboardingString2 =
          "{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"CONTRACT_REGISTRATION\",\"institution\":null,\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null}";

  final String onboardingAttachmentString =
          "{\"onboarding\":{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"FOR_APPROVE\",\"institution\":null,\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null},\"attachment\":{"
                  + "\"templatePath\": null, \"templateVersion\": null, \"name\": null, \"mandatory\": null, \"generated\": null, \"workflowType\": null, \"workflowState\": null, \"order\": null}}";

  final String onboardingWithoutInstitutionIdString =
          "{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"FOR_APPROVE\",\"institution\":{\"id\":null},\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null}";

  final String onboardingWithInstitutionIdString =
          "{\"id\":\"id\",\"tenantId\":\"AR\",\"productId\":\"prod-test\",\"testEnvProductIds\":null,\"workflowType\":\"FOR_APPROVE\",\"institution\":{\"id\":\"inst123\"},\"users\":null,\"aggregates\":null,\"pricingPlan\":null,\"billing\":null,\"signContract\":null,\"expiringDate\":null,\"status\":\"REQUEST\",\"workflowInstanceId\":null,\"createdAt\":null,\"updatedAt\":null,\"activatedAt\":null,\"deletedAt\":null,\"reasonForReject\":null,\"isAggregator\":null}";

  final String latestDocumentString = "{ \"id\": \"doc-001\", \"type\": \"INSTITUTION\", \"onboardingId\": \"onb-123\", \"productId\": \"prod-456\", \"attachmentName\": \"contract_attachment.pdf\", \"checksum\": \"a3f5c2d1e8b7094f6a2e1d3c5b8f7e2a1\", \"contractVersion\": \"1.0.0\", \"contractTemplate\": \"STANDARD_TEMPLATE\", \"contractSigned\": \"false\", \"contractFilename\": \"contract_2026_05_06.pdf\", \"rootOnboardingId\": \"onb-root-789\", \"createdAt\": \"2026-05-06T09:00:00\", \"updatedAt\": \"2026-05-06T10:30:00\", \"deletedAt\": null, \"activatedAt\": \"2026-05-06T09:15:00\", \"signingStep\": 1 }";

  static ExecutionContext executionContext;

  static {
    executionContext = mock(ExecutionContext.class);
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
  }

  @Test
  void startAndWaitOrchestration_failedOrchestration() throws Exception {
    // given
    @SuppressWarnings("unchecked")
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Map.of("x-selfcare-uid", "requester-id", "X-Tenant-Id", "AR")).when(req).getHeaders();

    final Map<String, String> queryParams = new HashMap<>();
    final String onboardingId = "onboardingId";
    queryParams.put("onboardingId", onboardingId);
    queryParams.put("timeout", "10");
    doReturn(queryParams).when(req).getQueryParameters();

    final Optional<String> queryBody = Optional.empty();
    doReturn(queryBody).when(req).getBody();

    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                    invocation -> {
                      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
                      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                              .status(status);
                    })
            .when(req)
            .createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    final DurableClientContext durableContext = mock(DurableClientContext.class);
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final String scheduleNewOrchestrationInstance = "scheduleNewOrchestrationInstance";
    doReturn(client).when(durableContext).getClient();
    doReturn(scheduleNewOrchestrationInstance)
            .when(client)
            .scheduleNewOrchestrationInstance(eq("Onboardings"), anyString());

    // when
    HttpResponseMessage responseMessage = function.startOrchestration(req, durableContext, context);

    // then
    verify(client, times(1)).waitForInstanceCompletion(anyString(), any(), anyBoolean());
    verify(client).close();
    assertEquals(HttpStatus.INTERNAL_SERVER_ERROR.value(), responseMessage.getStatusCode());
  }

  @ParameterizedTest
  @ValueSource(strings = {"async", "completed", "timeout", "scheduling-error"})
  void startOrchestration_closesClient(String outcome) throws Exception {
    DurableTaskClient client = mock(DurableTaskClient.class);
    DurableClientContext durableContext = mock(DurableClientContext.class);
    when(durableContext.getClient()).thenReturn(client);
    RuntimeException schedulingError = new IllegalStateException("Scheduling failed");
    if ("scheduling-error".equals(outcome)) {
      when(client.scheduleNewOrchestrationInstance(eq("Onboardings"), anyString()))
          .thenThrow(schedulingError);
    } else {
      when(client.scheduleNewOrchestrationInstance(eq("Onboardings"), anyString()))
          .thenReturn("instanceId");
    }

    Map<String, String> query = new HashMap<>(Map.of("onboardingId", "onboardingId"));
    if ("completed".equals(outcome) || "timeout".equals(outcome)) {
      query.put("timeout", "10");
      if ("timeout".equals(outcome)) {
        when(client.waitForInstanceCompletion("instanceId", Duration.ofSeconds(10), true))
            .thenThrow(new TimeoutException());
      } else {
        // The SDK exposes no public constructor for this final result type.
        var constructor = OrchestrationMetadata.class.getDeclaredConstructor(
            OrchestrationState.class, DataConverter.class, boolean.class);
        constructor.setAccessible(true);
        OrchestrationMetadata metadata = constructor.newInstance(
            OrchestrationState.newBuilder()
                .setOrchestrationStatus(OrchestrationStatus.ORCHESTRATION_STATUS_COMPLETED)
                .build(),
            null, true);
        when(client.waitForInstanceCompletion("instanceId", Duration.ofSeconds(10), true))
            .thenReturn(metadata);
      }
    }
    when(durableContext.createCheckStatusResponse(any(), eq("instanceId")))
        .thenReturn(new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
            .status(HttpStatus.ACCEPTED).build());

    Map<String, String> ar = Map.of("X-Tenant-Id", "AR");
    if ("scheduling-error".equals(outcome)) {
      assertSame(schedulingError, assertThrows(IllegalStateException.class,
          () -> startOrchestrationRequest(ar, durableContext, query)));
    } else {
      HttpResponseMessage response =
          startOrchestrationRequest(ar, durableContext, query);
      assertEquals("completed".equals(outcome) ? 200 : 202, response.getStatusCode());
    }

    var order = inOrder(client, durableContext);
    order.verify(durableContext).getClient();
    order.verify(client).scheduleNewOrchestrationInstance(eq("Onboardings"), anyString());
    if (query.containsKey("timeout")) {
      order.verify(client).waitForInstanceCompletion("instanceId", Duration.ofSeconds(10), true);
    }
    if ("async".equals(outcome) || "timeout".equals(outcome)) {
      order.verify(durableContext).createCheckStatusResponse(any(), eq("instanceId"));
    }
    order.verify(client).close();
    verify(client).close();
    verify(durableContext).getClient();
  }

  @ParameterizedTest
  @ValueSource(strings = {"x-tenant-id", "X-Tenant-Id", "X-TENANT-ID"})
  void startOrchestration_acceptsTenantHeaderCaseInsensitively(String headerName) {
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final DurableClientContext durableContext = mock(DurableClientContext.class);
    doReturn(client).when(durableContext).getClient();
    doReturn("instanceId")
        .when(client)
        .scheduleNewOrchestrationInstance(eq("Onboardings"), anyString());

    startOrchestrationRequest(Map.of(headerName, "AR"), durableContext);

    ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
    verify(client).scheduleNewOrchestrationInstance(eq("Onboardings"), input.capture());
    assertTrue(input.getValue().contains("\"tenantId\":\"AR\""));
  }

  @Test
  void startOrchestration_rejectsMissingTenantHeader() {
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final DurableClientContext durableContext = mock(DurableClientContext.class);
    doReturn(client).when(durableContext).getClient();

    HttpResponseMessage responseMessage = startOrchestrationRequest(Map.of(), durableContext);

    assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    assertEquals("Invalid tenant context", responseMessage.getBody());
    verify(client, never()).scheduleNewOrchestrationInstance(anyString(), anyString());
  }

  private HttpResponseMessage startOrchestrationRequest(
      Map<String, String> headers, DurableClientContext durableContext) {
    return startOrchestrationRequest(
        headers, durableContext, Map.of("onboardingId", "onboardingId"));
  }

  private HttpResponseMessage startOrchestrationRequest(
      Map<String, String> headers, DurableClientContext durableContext,
      Map<String, String> queryParams) {
    @SuppressWarnings("unchecked")
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(queryParams).when(req).getQueryParameters();
    doReturn(headers).when(req).getHeaders();
    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                invocation ->
                    new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                        .status((HttpStatus) invocation.getArguments()[0]))
        .when(req)
        .createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    return function.startOrchestration(req, durableContext, context);
  }

  @Test
  void startOrchestration_tracksRequesterFromTokenIgnoringDeclaredHeader() {
    // given
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final DurableClientContext durableContext = mock(DurableClientContext.class);
    doReturn(client).when(durableContext).getClient();
    doReturn("instanceId")
        .when(client)
        .scheduleNewOrchestrationInstance(eq("Onboardings"), anyString());

    // when
    startOrchestrationRequest(Map.of("X-Tenant-Id", "AR", "x-selfcare-uid", "pippo"), durableContext);

    // then
    verify(client).scheduleNewOrchestrationInstance(eq("Onboardings"), anyString());
    verify(telemetryService)
        .trackFunction(
            eq("StartOnboardingOrchestration"),
            any(),
            eq(SeverityLevel.Information),
            argThat(
                properties ->
                    "requester-id".equals(properties.get("userId"))
                        && "pippo".equals(properties.get("declaredUserId"))
                        && "true".equals(properties.get("declaredUserIdMismatch"))));
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" \t\n"})
  void onboardingsOrchestrator_throwExceptionIfOnboardingNotPresent(String activityResult) {
    final String onboardingId = "onboardingId";
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    String input = orchestrationInput(new OnboardingOrchestrationInput(onboardingId, "PNPG"));
    when(orchestrationContext.getInput(String.class)).thenReturn(input);
    when(orchestrationContext.getInstanceId()).thenReturn("instanceId");
    Task<String> task = mockTaskWithValue(activityResult);
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), eq(input), any(TaskOptions.class), eq(String.class)))
        .thenReturn(task);
    Logger logger = mock(Logger.class);
    ExecutionContext functionContext = mock(ExecutionContext.class);
    when(functionContext.getLogger()).thenReturn(logger);

    ResourceNotFoundException exception = assertThrows(
            ResourceNotFoundException.class,
            () -> function.onboardingsOrchestrator(orchestrationContext, functionContext));

    assertEquals("Onboarding with id onboardingId not found!", exception.getMessage());
    verify(service, times(1))
            .updateOnboardingStatusAndInstanceId(
                    onboardingId, OnboardingStatus.FAILED, "instanceId");
    verify(logger).info("Error during workflow execution: " + exception.getMessage());
    verify(telemetryService).trackFunction(
        any(), contains(exception.getMessage()), eq(SeverityLevel.Warning),
        eq(Map.of("onboardingId", onboardingId)));
    verify(service, never()).getOnboarding(anyString());
    verify(service, never()).updateOnboardingStatus(anyString(), any(), any());
    verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY), eq(input), any(TaskOptions.class), eq(String.class));
    assertNull(TenantContext.currentTenant());
  }

  @ParameterizedTest
  @ValueSource(strings = {"AR", "PNPG"})
  void getOnboardingActivity_returnsOnboardingJsonInInputTenant(String tenant)
      throws JsonProcessingException {
    Onboarding onboarding = Utils.readOnboardingValue(objectMapper, onboardingString);
    onboarding.setTenantId(tenant);
    String input = orchestrationInput(new OnboardingOrchestrationInput(onboarding.getId(), tenant));
    when(service.getOnboarding(onboarding.getId())).thenAnswer(invocation -> {
      assertEquals(tenant, TenantContext.requiredTenant());
      return Optional.of(onboarding);
    });

    String result = function.getOnboardingActivity(input, executionContext);

    assertEquals(objectMapper.valueToTree(onboarding), objectMapper.readTree(result));
    verify(service).getOnboarding(onboarding.getId());
    assertNull(TenantContext.currentTenant());
  }

  @ParameterizedTest
  @ValueSource(strings = {"AR", "PNPG"})
  void getOnboardingActivity_returnsEmptyStringIfOnboardingNotPresent(String tenant) {
    String input = orchestrationInput(new OnboardingOrchestrationInput("missingId", tenant));
    when(service.getOnboarding("missingId")).thenAnswer(invocation -> {
      assertEquals(tenant, TenantContext.requiredTenant());
      return Optional.empty();
    });

    assertEquals("", function.getOnboardingActivity(input, executionContext));

    verify(service).getOnboarding("missingId");
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void getOnboardingActivity_propagatesReadFailureAndRestoresTenant() {
    String input = orchestrationInput(new OnboardingOrchestrationInput("onboardingId", "PNPG"));
    RuntimeException failure = new IllegalStateException("RequestRateTooLarge");
    when(service.getOnboarding("onboardingId")).thenAnswer(invocation -> {
      assertEquals("PNPG", TenantContext.requiredTenant());
      throw failure;
    });

    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      assertSame(failure, assertThrows(IllegalStateException.class,
          () -> function.getOnboardingActivity(input, executionContext)));
      assertEquals("AR", TenantContext.requiredTenant());
    }

    verify(service).getOnboarding("onboardingId");
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void onboardingsOrchestrator_handlesGetOnboardingActivityFailure() {
    String input = orchestrationInput(new OnboardingOrchestrationInput("onboardingId", "AR"));
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(input);
    when(orchestrationContext.getInstanceId()).thenReturn("instanceId");
    Task<String> task = mockTaskWithValue("");
    TaskFailedException failure = mock(TaskFailedException.class);
    when(failure.getMessage()).thenReturn("RequestRateTooLarge");
    when(task.await()).thenThrow(failure);
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), eq(input), any(TaskOptions.class), eq(String.class)))
        .thenReturn(task);

    assertSame(failure, assertThrows(TaskFailedException.class,
        () -> function.onboardingsOrchestrator(orchestrationContext, executionContext)));

    verify(service).updateOnboardingStatusAndInstanceId(
        "onboardingId", OnboardingStatus.FAILED, "instanceId");
    verify(service, never()).getOnboarding(anyString());
    verify(service, never()).updateOnboardingStatus(anyString(), any(), any());
    assertNull(TenantContext.currentTenant());
  }

  @ParameterizedTest
  @ValueSource(strings = {"WORKER", "UNKNOWN"})
  void onboardingsOrchestrator_refusesOnboardingsOfAnotherEngineBeforeAnyEffect(String engine) {
    Onboarding onboarding = getOnboarding();
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
    onboarding.setEngine(engine);
    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    assertThrows(IllegalArgumentException.class,
        () -> function.onboardingsOrchestrator(orchestrationContext, executionContext));

    verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext, times(1)).callActivity(anyString(), any(), any(), any());
    verifyNoInteractions(service);
  }

  @Test
  void onboardingsOrchestrator_marksFailedInTheTenantOfTheInput() {
    String input = orchestrationInput(new OnboardingOrchestrationInput("onboardingId", "PNPG"));
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(input);
    when(orchestrationContext.getInstanceId()).thenReturn("instanceId");
    Task<String> task = mockTaskWithValue("");
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), eq(input), any(TaskOptions.class), eq(String.class)))
        .thenReturn(task);
    List<String> tenants = new ArrayList<>();
    doAnswer(invocation -> tenants.add(String.valueOf(TenantContext.currentTenant())))
        .when(service)
        .updateOnboardingStatusAndInstanceId(any(), any(), any());

    assertThrows(ResourceNotFoundException.class,
        () -> function.onboardingsOrchestrator(orchestrationContext, executionContext));

    assertEquals(List.of("PNPG"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void onboardingsOrchestrator_readsThroughActivityWithRetryOnReplay(boolean replaying) {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
    onboarding.setStatus(OnboardingStatus.REQUEST);
    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    when(orchestrationContext.getIsReplaying()).thenReturn(replaying);
    String input = orchestrationInput(new OnboardingOrchestrationInput(onboarding.getId(), "AR"));

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<TaskOptions> retryOptions = ArgumentCaptor.forClass(TaskOptions.class);
    InOrder order = inOrder(orchestrationContext, service);
    order.verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY),
        eq(input),
        retryOptions.capture(),
        eq(String.class));
    assertNotNull(retryOptions.getValue());
    order.verify(orchestrationContext).callActivity(
        eq(SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY), any(),
        same(retryOptions.getValue()), eq(String.class));
    order.verify(service).updateOnboardingStatus(
        "onboardingId", OnboardingStatus.REQUEST, OnboardingStatus.TOBEVALIDATED);
    verify(service, never()).getOnboarding(anyString());
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void onboardingsOrchestrator_logsUnsupportedWorkflow() {
    final String onboardingId = "onboardingId";
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class))
        .thenReturn(
            orchestrationInput(new it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput(onboardingId, "AR")));
    when(orchestrationContext.getIsReplaying()).thenReturn(false);

    Onboarding onboarding = new Onboarding();
    onboarding.setId(onboardingId);
    onboarding.setTenantId("AR");
    onboarding.setWorkflowType(WorkflowType.USERS_IMPORT);
    Task<String> task = mockTaskWithValue(Utils.getOnboardingString(objectMapper, onboarding));
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
        .thenReturn(task);

    Logger logger = mock(Logger.class);
    ExecutionContext functionContext = mock(ExecutionContext.class);
    when(functionContext.getLogger()).thenReturn(logger);

    IllegalArgumentException exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> function.onboardingsOrchestrator(orchestrationContext, functionContext));

    assertEquals(
        "Workflow options not found for onboardingId onboardingId and workflowType USERS_IMPORT",
        exception.getMessage());
    verify(logger).severe(exception.getMessage());
    verify(service, never())
        .updateOnboardingStatusAndInstanceId(anyString(), any(OnboardingStatus.class), anyString());
  }

  @Test
  void onboardingsOrchestrator_rejectsOnboardingOfAnotherTenant() {
    IllegalArgumentException exception = runOrchestratorForOnboardingTenant("PNPG");

    assertEquals("Conflicting tenant context", exception.getMessage());
  }

  @Test
  void onboardingsOrchestrator_attributesOnboardingWithoutTenantToInputTenant() {
    // strict isolation off: the tenant check passes and the orchestration reaches the workflow
    IllegalArgumentException exception = runOrchestratorForOnboardingTenant(null);

    assertTrue(exception.getMessage().startsWith("Workflow options not found"));
  }

  private IllegalArgumentException runOrchestratorForOnboardingTenant(String onboardingTenant) {
    final String onboardingId = "onboardingId";
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class))
        .thenReturn(
            orchestrationInput(new it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput(onboardingId, "AR")));

    Onboarding onboarding = new Onboarding();
    onboarding.setId(onboardingId);
    onboarding.setTenantId(onboardingTenant);
    onboarding.setWorkflowType(WorkflowType.USERS_IMPORT);
    Task<String> task = mockTaskWithValue(Utils.getOnboardingString(objectMapper, onboarding));
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
        .thenReturn(task);

    return assertThrows(
        IllegalArgumentException.class,
        () -> function.onboardingsOrchestrator(orchestrationContext, executionContext));
  }

  @Test
  void onboardingsOrchestratorContractUpdateRequest() {
    Onboarding onboarding = contractUpdateOnboarding(OnboardingStatus.REQUEST);
    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(4)).callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(
        List.of(GET_ONBOARDING_ACTIVITY, BUILD_CONTRACT_ACTIVITY_NAME, SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, SEND_MAIL_REGISTRATION_FOR_CONTRACT),
        captorActivity.getAllValues());
    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorContractUpdatePending() {
    Onboarding onboarding = contractUpdateOnboarding(OnboardingStatus.PENDING);
    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7)).callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(
        List.of(
            GET_ONBOARDING_ACTIVITY,
            SYNC_PRODUCT_USERS_ACTIVITY,
            STORE_ONBOARDING_ACTIVATEDAT,
            ACTIVATE_CONTRACT_ACTIVITY,
            SEND_MAIL_COMPLETION_ACTIVITY,
            OVERRIDE_PENDING_ONBOARDINGS,
            CLEAR_CONTRACT_UPDATE_REQUIRED_ACTIVITY),
        captorActivity.getAllValues());
    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  private static Onboarding contractUpdateOnboarding(OnboardingStatus status) {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setReferenceOnboardingId("adhesionId");
    onboarding.setStatus(status);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_UPDATE);
    onboarding.setUsers(List.of(new User()));
    onboarding.setInstitution(new Institution());
    return onboarding;
  }

  @Test
  void syncProductUsers() {
    function.syncProductUsers(onboardingStringBase, executionContext);

    verify(completionService, times(1)).syncProductUsers(any());
  }

  @Test
  void activateContract() {
    function.activateContract(onboardingStringBase, executionContext);

    verify(completionService, times(1)).activateContract(any());
  }

  @Test
  void clearContractUpdateRequired() {
    function.clearContractUpdateRequired(onboardingStringBase, executionContext);

    verify(completionService, times(1)).clearContractUpdateRequired(any());
  }

  @Test
  void onboardingsOrchestratorContractRegistration() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    UserRequester userRequester =
        UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT, captorActivity.getAllValues().get(3));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(5));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorContractRegistration_PRVMerchant() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
    onboarding.setUsers(users);
    Institution institution = new Institution();
    institution.setTaxCode("taxCode");
    institution.setAtecoCodes(List.of("21.1.1"));
    institution.setLegalForm("srl");
    onboarding.setInstitution(institution);

    UserRequester userRequester =
        UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT, captorActivity.getAllValues().get(3));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(5));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingOrchestratorContractRegistrationAggregator() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR);
    onboarding.setUsers(users);

    UserRequester userRequester =
        UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_AGGREGATES_CSV_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(3));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(5));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(6));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingOrchestratorContractRegistrationAggregator_Pending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    AggregateInstitution aggregate1 = new AggregateInstitution();
    aggregate1.setTaxCode("code1");
    AggregateInstitution aggregate2 = new AggregateInstitution();
    aggregate1.setTaxCode("code2");
    AggregateInstitution aggregate3 = new AggregateInstitution();
    aggregate1.setTaxCode("code3");
    onboarding.setAggregates(List.of(aggregate1, aggregate2, aggregate3));
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> verifyTask = mockTaskWithValue(onboardingWithoutInstitutionIdString);
    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    // With the new batch orchestrator, we call ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR once
    // instead of calling ONBOARDINGS_AGGREGATE_ORCHESTRATOR for each aggregate
    Mockito.verify(orchestrationContext, times(1))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR), any(), any());

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingOrchestratorContractRegistrationAggregatorWithExistsAggregateOnboarding_Pending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    AggregateInstitution aggregate1 = new AggregateInstitution();
    aggregate1.setTaxCode("code1");
    AggregateInstitution aggregate2 = new AggregateInstitution();
    aggregate1.setTaxCode("code2");
    AggregateInstitution aggregate3 = new AggregateInstitution();
    aggregate1.setTaxCode("code3");
    onboarding.setAggregates(List.of(aggregate1, aggregate2, aggregate3));
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION_AGGREGATOR);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> verifyTask2 = mockTaskWithValue("false");
    Task<String> verifyWithInstitution = mockTaskWithValue(onboardingWithInstitutionIdString);
    Task<String> verifyWithoutInstitution = mockTaskWithValue(onboardingWithoutInstitutionIdString);

    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyWithInstitution)  // 1
            .thenReturn(verifyWithInstitution)  // 2
            .thenReturn(verifyWithoutInstitution);
    when(orchestrationContext.callActivity(eq(EXISTS_DELEGATION_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask2);
    Task<String> createDelegationTask = mockTaskWithValue("delegation-created");
    when(orchestrationContext.callActivity(eq(CREATE_DELEGATION_ACTIVITY), any(), eq(String.class)))
            .thenReturn(createDelegationTask);
    Task<String> createUserTask = mockTaskWithValue("user-created");
    when(orchestrationContext.callActivity(eq(CREATE_USERS_ACTIVITY), any(), eq(String.class)))
            .thenReturn(createUserTask);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    // With the new batch orchestrator, we call ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR once
    Mockito.verify(orchestrationContext, times(1))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR), any(), any());

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingOrchestratorIncrementRegistrationAggregator_Pending_delgationAlreadyExists() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    AggregateInstitution aggregate1 = new AggregateInstitution();
    aggregate1.setTaxCode("code1");
    AggregateInstitution aggregate2 = new AggregateInstitution();
    aggregate2.setTaxCode("code2");
    onboarding.setAggregates(List.of(aggregate1, aggregate2));
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);
    onboarding.setWorkflowType(WorkflowType.INCREMENT_REGISTRATION_AGGREGATOR);

    TaskOrchestrationContext orchestrationContext =
            mockTaskOrchestrationContextForIncrementAggregator(onboarding, "true");
    String originalInput = Utils.getOnboardingString(objectMapper, onboarding);
    Task<String> resolvedTask = mockTaskWithValue(originalInput);
    when(orchestrationContext.callActivity(eq(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY), eq(originalInput), any(), eq(String.class)))
            .thenReturn(resolvedTask);
    Task<String> verifyTask = mockTaskWithValue(onboardingWithoutInstitutionIdString);
    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    InOrder inOrder = inOrder(orchestrationContext);
    inOrder.verify(orchestrationContext).callActivity(eq(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY), eq(originalInput), any(), eq(String.class));
    inOrder.verify(orchestrationContext).callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR), any(), eq(String.class));
    inOrder.verify(orchestrationContext).callActivity(eq(CREATE_USERS_ACTIVITY), eq(originalInput), any(), eq(String.class));
    inOrder.verify(orchestrationContext).callActivity(eq(STORE_ONBOARDING_ACTIVATEDAT), eq(originalInput), any(), eq(String.class));

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingOrchestratorIncrementRegistrationAggregator_Pending_delgationNotExists() {
    Onboarding onboarding = getOnboarding();
    onboarding.getInstitution().setId(null);
    TaskOrchestrationContext orchestrationContext =
            mockTaskOrchestrationContextForIncrementAggregator(onboarding, "false");
    String originalInput = Utils.getOnboardingString(objectMapper, onboarding);
    Onboarding resolved = Utils.readOnboardingValue(objectMapper, originalInput);
    resolved.getInstitution().setId("resolved-aggregator-id");
    Task<String> resolvedTask = mockTaskWithValue(Utils.getOnboardingString(objectMapper, resolved));
    when(orchestrationContext.callActivity(eq(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY), eq(originalInput), any(), eq(String.class)))
            .thenReturn(resolvedTask);
    Task<String> verifyTask = mockTaskWithValue(onboardingWithoutInstitutionIdString);
    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> batchInputCaptor = ArgumentCaptor.forClass(String.class);
    InOrder inOrder = inOrder(orchestrationContext);
    inOrder.verify(orchestrationContext).callActivity(eq(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY), eq(originalInput), any(), eq(String.class));
    inOrder.verify(orchestrationContext).callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR), batchInputCaptor.capture(), eq(String.class));
    inOrder.verify(orchestrationContext).callActivity(eq(CREATE_USERS_ACTIVITY), eq(Utils.getOnboardingString(objectMapper, resolved)), any(), eq(String.class));
    inOrder.verify(orchestrationContext).callActivity(eq(STORE_ONBOARDING_ACTIVATEDAT), eq(originalInput), any(), eq(String.class));
    AggregatesBatchOrchestratorInput batchInput = Utils.readAggregatesBatchInput(objectMapper, batchInputCaptor.getValue());
    assertEquals(onboarding.getAggregates().size(), batchInput.getAggregateOrchestratorInputs().size());
    batchInput.getAggregateOrchestratorInputs().forEach(input ->
            assertEquals("resolved-aggregator-id", Utils.readOnboardingAggregateOrchestratorInputValue(objectMapper, input).getInstitution().getId()));
    assertNull(onboarding.getInstitution().getId());

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingOrchestratorConfirmationAggregator() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATOR);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_AGGREGATES_CSV_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(3));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingOrchestratorConfirmationAggregator_Pending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    AggregateInstitution aggregate1 = new AggregateInstitution();
    aggregate1.setTaxCode("code1");
    AggregateInstitution aggregate2 = new AggregateInstitution();
    aggregate1.setTaxCode("code2");
    AggregateInstitution aggregate3 = new AggregateInstitution();
    aggregate1.setTaxCode("code3");
    onboarding.setAggregates(List.of(aggregate1, aggregate2, aggregate3));
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATOR);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> verifyTask = mockTaskWithValue(onboardingWithoutInstitutionIdString);
    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    // With the new batch orchestrator, we call ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR once
    Mockito.verify(orchestrationContext, times(1))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR), any(), any());

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  private static Onboarding getOnboarding() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    AggregateInstitution aggregate1 = new AggregateInstitution();
    aggregate1.setTaxCode("code1");
    AggregateInstitution aggregate2 = new AggregateInstitution();
    aggregate2.setTaxCode("code2");
    onboarding.setAggregates(List.of(aggregate1, aggregate2));
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);
    onboarding.setWorkflowType(WorkflowType.INCREMENT_REGISTRATION_AGGREGATOR);
    return onboarding;
  }

  @Test
  void onboardingsOrchestratorNewAdminRequest() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.USERS);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT, captorActivity.getAllValues().get(3));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorForApprove() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(2))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY, captorActivity.getAllValues().get(1));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.TOBEVALIDATED);
  }

  @Test
  void onboardingsOrchestratorForApproveWhenToBeValidated() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
    onboarding.setUsers(users);
    onboarding.setProcessedByUserUid("approver-uid");

    UserRequester userRequester =
        UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(
            SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY,
            captorActivity.getAllValues().get(3));
    assertEquals(
            UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY,
            captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(5));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(6));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorForApproveWhenToBeValidatedWithoutApproverDoesNotAdvance() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    users.add(new User());
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE);
    onboarding.setUsers(users);
    // no processedByUserUid: orchestration triggered without a manual approval (phantom trigger)

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY), any(), any(TaskOptions.class), eq(String.class));
    verify(orchestrationContext, times(1)).callActivity(any(), any(), any(), any());
    verify(service, never()).updateOnboardingStatus(eq(onboarding.getId()), any(), any());
    verify(telemetryService, times(1))
        .trackFunction(eq(ONBOARDINGS), anyString(), eq(SeverityLevel.Warning), any());
  }

  @Test
  void onboardingsOrchestratorForApprovePtWhenToBeValidatedWithoutApproverDoesNotAdvance() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setInstitution(new Institution());
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_PT);
    // no processedByUserUid: orchestration triggered without a manual approval (phantom trigger)

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY), any(), any(TaskOptions.class), eq(String.class));
    verify(orchestrationContext, times(1)).callActivity(any(), any(), any(), any());
    verify(service, never()).updateOnboardingStatus(eq(onboarding.getId()), any(), any());
    verify(telemetryService, times(1))
        .trackFunction(eq(ONBOARDINGS), anyString(), eq(SeverityLevel.Warning), any());
  }

  @Test
  void onboardingsOrchestratorForApproveGpuWhenToBeValidatedWithoutApproverDoesNotAdvance() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    users.add(new User());
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_GPU);
    onboarding.setUsers(users);
    // no processedByUserUid: orchestration triggered without a manual approval (phantom trigger)

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    verify(orchestrationContext).callActivity(
        eq(GET_ONBOARDING_ACTIVITY), any(), any(TaskOptions.class), eq(String.class));
    verify(orchestrationContext, times(1)).callActivity(any(), any(), any(), any());
    verify(service, never()).updateOnboardingStatus(eq(onboarding.getId()), any(), any());
    verify(telemetryService, times(1))
        .trackFunction(eq(ONBOARDINGS), anyString(), eq(SeverityLevel.Warning), any());
  }

  @Test
  void onboardingOrchestratorTspConfirmationSendsCompletionEmail() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION);
    Institution institution = new Institution();
    institution.setInstitutionType(InstitutionType.TSP);
    onboarding.setInstitution(institution);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingOrchestratorTspConfirmationRequestDoesNotSendEmail() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION);
    Institution institution = new Institution();
    institution.setInstitutionType(InstitutionType.TSP);
    onboarding.setInstitution(institution);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(3))
        .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    verify(service).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorConfirmationWithTestProductIds() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION);
    onboarding.setInstitution(new Institution());
    onboarding.setTestEnvProductIds(List.of("test1"));

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(9))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(6));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(7));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(8));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingOrchestratorConfirmAggregate() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONFIRMATION_AGGREGATE);
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    Mockito.verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(CREATE_DELEGATION_ACTIVITY, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(5));

    Mockito.verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
    Mockito.verify(completionService, times(0)).sendCompletedEmailAggregate(any());

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingsAggregateOrchestrator() {
    TaskOrchestrationContext orchestrationContext = mockTaskAggregateOrchestrationContext();
    Task<Object> mockTask = Mockito.mock(Task.class);
    when(orchestrationContext.callSubOrchestrator(any(), any(), any())).thenReturn(mockTask);

    function.onboardingsAggregateOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(2))
            .callActivity(captorActivity.capture(), any(), any(), any());
    verify(orchestrationContext, times(1)).callSubOrchestrator(eq("Onboardings"), any(), any());
    assertEquals(EXISTS_DELEGATION_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(
            CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY, captorActivity.getAllValues().get(1));
  }

  @Test
  void onboardingsAggregateOrchestrator_resourceNotFound() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString);

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(eq(EXISTS_DELEGATION_ACTIVITY), any(), any(), any()))
        .thenReturn(task);
    when(task.await()).thenReturn("false");
    when(orchestrationContext.callActivity(
            eq(CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY), any(), any(), any()))
        .thenThrow(ResourceNotFoundException.class);
    when(executionContext.getFunctionName()).thenReturn("functionName");

    assertThrows(
        ResourceNotFoundException.class,
        () -> function.onboardingsAggregateOrchestrator(orchestrationContext, executionContext));

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(2))
        .callActivity(captorActivity.capture(), any(), any(), any());

    assertEquals(EXISTS_DELEGATION_ACTIVITY, captorActivity.getAllValues().get(0));
    // the aggregator onboarding ("id") must not be marked FAILED when the aggregate cannot be created
    verify(service, never()).updateOnboardingStatusAndInstanceId(any(), any(), any());
  }

  @Test
  void onboardingsAggregateOrchestrator_subOrchestratorFailed_marksAggregateFailed() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString);
    when(orchestrationContext.getInstanceId()).thenReturn("instance-id");
    Task delegationTask = mock(Task.class);
    when(delegationTask.await()).thenReturn("false");
    when(orchestrationContext.callActivity(eq(EXISTS_DELEGATION_ACTIVITY), any(), any(), any()))
        .thenReturn(delegationTask);
    Task createTask = mock(Task.class);
    when(createTask.await()).thenReturn("aggregate-onboarding-id");
    when(orchestrationContext.callActivity(
            eq(CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY), any(), any(), any()))
        .thenReturn(createTask);
    Task subTask = mock(Task.class);
    when(subTask.await()).thenThrow(mock(TaskFailedException.class));
    when(orchestrationContext.callSubOrchestrator(eq("Onboardings"), any(), any())).thenReturn(subTask);

    assertThrows(
        TaskFailedException.class,
        () -> function.onboardingsAggregateOrchestrator(orchestrationContext, executionContext));

    verify(service)
        .updateOnboardingStatusAndInstanceId(
            "aggregate-onboarding-id", OnboardingStatus.FAILED, "instance-id");
    verify(service, never()).updateOnboardingStatusAndInstanceId(eq("id"), any(), any());
  }

  @Test
  void onboardingsAggregateOrchestrator_taskFailed() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString);

    when(orchestrationContext.callActivity(eq(EXISTS_DELEGATION_ACTIVITY), any(), any(), any()))
        .thenThrow(TaskFailedException.class);

    verify(orchestrationContext, times(0))
        .callActivity(eq(CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY), any(), any(), any());

    verify(service, times(0))
        .updateOnboardingStatusAndInstanceId(
            null, OnboardingStatus.FAILED, orchestrationContext.getInstanceId());
  }

    @Test
    void onboardingsAggregateBatchOrchestrator_singleBatch() throws JsonProcessingException {
    // Prepare batch input with 3 aggregates (less than batch size of 5)
    List<String> aggregateInputs = List.of(
            "{\"id\":\"agg1\",\"productId\":\"prod-test\"}",
            "{\"id\":\"agg2\",\"productId\":\"prod-test\"}",
            "{\"id\":\"agg3\",\"productId\":\"prod-test\"}"
    );
    it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput batchInput =
            new it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput(
                    "onboardingId", aggregateInputs, 0);

    String batchInputString = objectMapper.writeValueAsString(batchInput);

    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(batchInputString);
    when(orchestrationContext.getIsReplaying()).thenReturn(false);

    Task task = mock(Task.class);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class)))
            .thenReturn(task);

    function.onboardingsAggregateBatchOrchestrator(orchestrationContext, executionContext);

    // verify telemetry service was called when not replaying
    verify(telemetryService, atLeastOnce()).trackFunction(any(), any(), any(), any());
    // Verify all 3 aggregates were processed in a single batch
    verify(orchestrationContext, times(3))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class));
    verify(task, times(3)).await();
    // No continueAsNew should be called since all items fit in one batch
    verify(orchestrationContext, never()).continueAsNew(any());
    }

    @Test
    void onboardingsAggregateBatchOrchestrator_replay() throws JsonProcessingException {
    // Prepare batch input
    List<String> aggregateInputs = List.of("{\"id\":\"agg1\"}");
    it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput batchInput =
            new it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput(
                    "onboardingId", aggregateInputs, 0);

    String batchInputString = objectMapper.writeValueAsString(batchInput);

    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(batchInputString);
    // SIMULATE REPLAY
    when(orchestrationContext.getIsReplaying()).thenReturn(true);

    Logger logger = mock(Logger.class);
    when(executionContext.getLogger()).thenReturn(logger);

    Task task = mock(Task.class);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class)))
            .thenReturn(task);

    function.onboardingsAggregateBatchOrchestrator(orchestrationContext, executionContext);

    // Verify logger was NEVER called during replay
    verify(telemetryService, never()).trackFunction(any(), any(), any(), any());
    }

    @Test
    void onboardingsAggregateBatchOrchestrator_partialFailure() throws JsonProcessingException {
    // Prepare batch input with 3 aggregates
    List<String> aggregateInputs = List.of(
            "{\"id\":\"agg1\"}",
            "{\"id\":\"agg2\"}",
            "{\"id\":\"agg3\"}"
    );
    it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput batchInput =
            new it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput(
                    "onboardingId", aggregateInputs, 0);

    String batchInputString = objectMapper.writeValueAsString(batchInput);

    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(batchInputString);
    when(orchestrationContext.getIsReplaying()).thenReturn(false);

    Task<String> successTask = mock(Task.class);
    Task<String> failedTask = mock(Task.class);

    // Second task fails
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), eq(aggregateInputs.get(0)), eq(String.class)))
            .thenReturn(successTask);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), eq(aggregateInputs.get(1)), eq(String.class)))
            .thenReturn(failedTask);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), eq(aggregateInputs.get(2)), eq(String.class)))
            .thenReturn(successTask);

    when(failedTask.await()).thenThrow(mock(TaskFailedException.class));

    function.onboardingsAggregateBatchOrchestrator(orchestrationContext, executionContext);

    // Verify severe log was called for the failure
    verify(telemetryService).trackFunction(any(), contains("failed during batch processing"), eq(SeverityLevel.Error), any());
    // Final summary reports the failed aggregates without blocking the flow
    verify(telemetryService).trackFunction(any(), contains("1/3 aggregates failed"), eq(SeverityLevel.Warning), any());

    // Verify all 3 aggregates were attempted
    verify(orchestrationContext, times(3))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class));

    // Verify await was called on all tasks even if one failed
    verify(successTask, times(2)).await();
    verify(failedTask, times(1)).await();

    verify(orchestrationContext, never()).continueAsNew(any());
    }

  @Test
  void onboardingsAggregateBatchOrchestrator_multipleBatches() throws JsonProcessingException {
    // Prepare batch input with 12 aggregates (more than batch size of 5, needs 3 batches)
    List<String> aggregateInputs = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      aggregateInputs.add("{\"id\":\"agg" + i + "\",\"productId\":\"prod-test\"}");
    }
    it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput batchInput =
            new it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput(
                    "onboardingId", aggregateInputs, 0);

    String batchInputString = objectMapper.writeValueAsString(batchInput);

    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(batchInputString);

    Task task = mock(Task.class);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class)))
            .thenReturn(task);
    when(orchestrationContext.createTimer(any(Duration.class))).thenReturn(task);

    function.onboardingsAggregateBatchOrchestrator(orchestrationContext, executionContext);

    // Verify all 12 aggregates were processed (5 + 5 + 2 in three batches within one orchestration)
    verify(orchestrationContext, times(12))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class));
    verify(task, times(14)).await(); // 12 for sub-orchestrators + 2 for timers
    // Verify timer was called between batches (2 times for 3 batches)
    verify(orchestrationContext, times(2)).createTimer(any(Duration.class));
    // No continueAsNew since we're under maxBatchesBeforeContinue (10)
    verify(orchestrationContext, never()).continueAsNew(any());
  }

  @Test
  void onboardingsAggregateBatchOrchestrator_continueFromIndex() throws JsonProcessingException {
    // Prepare batch input starting from index 5 (simulating continuation)
    List<String> aggregateInputs = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      aggregateInputs.add("{\"id\":\"agg" + i + "\",\"productId\":\"prod-test\"}");
    }
    it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput batchInput =
            new it.pagopa.selfcare.onboarding.dto.AggregatesBatchOrchestratorInput(
                    "onboardingId", aggregateInputs, 5); // Start from index 5

    String batchInputString = objectMapper.writeValueAsString(batchInput);

    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(batchInputString);

    Task task = mock(Task.class);
    when(orchestrationContext.callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class)))
            .thenReturn(task);

    function.onboardingsAggregateBatchOrchestrator(orchestrationContext, executionContext);

    // Should only process remaining 5 aggregates (from index 5 to 9)
    verify(orchestrationContext, times(5))
            .callSubOrchestrator(eq(ONBOARDINGS_AGGREGATE_ORCHESTRATOR), any(), eq(String.class));
    verify(task, times(5)).await();
    verify(orchestrationContext, never()).continueAsNew(any());
  }

  @Test
  void onboardingsOrchestratorImport() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.IMPORT);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(5))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingsOrchestratorImportWithSendCompletionMail() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.IMPORT);
    onboarding.setSendMailForImport(Boolean.TRUE);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingsOrchestratorNewAdmin() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.USERS);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(3));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingsOrchestratorRegistrationRequestApprove() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_PT);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(3))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(SEND_MAIL_REGISTRATION_REQUEST_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(SEND_MAIL_REGISTRATION_APPROVE_ACTIVITY, captorActivity.getAllValues().get(2));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.TOBEVALIDATED);
  }

  @Test
  void onboardingsOrchestratorForApprovePtWhenToBeValidated() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setInstitution(new Institution());
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_PT);
    onboarding.setProcessedByUserUid("approver-uid");

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  private String orchestrationInput(it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput input) {
    try {
      return objectMapper.writeValueAsString(input);
    } catch (JsonProcessingException e) {
      throw new RuntimeException(e);
    }
  }

  TaskOrchestrationContext mockTaskOrchestrationContext(Onboarding onboarding) {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    onboarding.setTenantId("AR");
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput(new it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput(onboarding.getId(), onboarding.getTenantId())));
    when(completionService.existsDelegation(any())).thenReturn("false");

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);

    when(orchestrationContext.callSubOrchestrator(any(), any())).thenReturn(task);
    when(orchestrationContext.callSubOrchestrator(any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn("false");
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    Task<String> getOnboardingTask =
        mockTaskWithValue(Utils.getOnboardingString(objectMapper, onboarding));
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
        .thenReturn(getOnboardingTask);
    return orchestrationContext;
  }

  TaskOrchestrationContext mockTaskAggregateOrchestrationContext() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString);
    when(completionService.existsDelegation(any())).thenReturn("false");

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);

    when(orchestrationContext.callSubOrchestrator(any(), any())).thenReturn(task);
    when(orchestrationContext.callSubOrchestrator(any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn("false");
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    return orchestrationContext;
  }

  TaskOrchestrationContext mockTaskOrchestrationContextForIncrementAggregator(
          Onboarding onboarding, String returnValue) {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    onboarding.setTenantId("AR");
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput(new it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput(onboarding.getId(), onboarding.getTenantId())));
    when(completionService.existsDelegation(any())).thenReturn("true");

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(orchestrationContext.callSubOrchestrator(any(), any())).thenReturn(task);
    when(orchestrationContext.callSubOrchestrator(any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn(returnValue);
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    Task<String> getOnboardingTask =
        mockTaskWithValue(Utils.getOnboardingString(objectMapper, onboarding));
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
        .thenReturn(getOnboardingTask);
    return orchestrationContext;
  }

  TaskOrchestrationContext mockTaskOrchestrationContextForUsersEa(
          Onboarding onboarding, List<DelegationResponse> delegationResponseList) {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    onboarding.setTenantId("AR");
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput(new it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput(onboarding.getId(), onboarding.getTenantId())));
    when(completionService.retrieveAggregates(any())).thenReturn(delegationResponseList);
    String delegationResponseListString =
            Utils.getDelegationResponseListString(objectMapper, delegationResponseList);

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn(delegationResponseListString);
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    Task<String> getOnboardingTask =
        mockTaskWithValue(Utils.getOnboardingString(objectMapper, onboarding));
    when(orchestrationContext.callActivity(
            eq(GET_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
        .thenReturn(getOnboardingTask);
    return orchestrationContext;
  }

  @Test
  void buildContract() {

    doNothing().when(service).createContract(any());

    function.buildContract(onboardingWorkflowString, executionContext);

    verify(service, times(1)).createContract(any());
  }

  @Test
  void buildAttachmentsAndSaveTokens_validBody_returnsAccepted() {
    // given
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Optional.of(onboardingString)).when(req).getBody();
    doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();

    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                    invocation -> {
                      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
                      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                              .status(status);
                    })
            .when(req)
            .createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    final DurableClientContext durableContext = mock(DurableClientContext.class);
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final String instanceId = "instanceId123";

    doReturn(client).when(durableContext).getClient();
    doReturn(instanceId)
            .when(client)
            .scheduleNewOrchestrationInstance("BuildAttachmentAndSaveToken", onboardingString);
    when(durableContext.createCheckStatusResponse(req, instanceId))
            .thenReturn(
                    new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                            .status(HttpStatus.ACCEPTED)
                            .build());

    // when
    HttpResponseMessage responseMessage =
            function.buildAttachmentsAndSaveTokens(req, durableContext, context);

    // then
    verify(client).close();
    assertEquals(HttpStatus.ACCEPTED.value(), responseMessage.getStatusCode());
  }

  @Test
  void buildAttachmentsAndSaveTokens_emptyBody_returnsBadRequest() {
    // given
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Optional.empty()).when(req).getBody();
    doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();

    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                    invocation -> {
                      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
                      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                              .status(status);
                    })
            .when(req)
            .createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    final DurableClientContext durableContext = mock(DurableClientContext.class);

    // when
    HttpResponseMessage responseMessage =
            function.buildAttachmentsAndSaveTokens(req, durableContext, context);

    // then
    assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    assertEquals("Body can not be empty", responseMessage.getBody());
  }

  @Test
  void buildAttachmentAndSaveToken_invokeActivity() throws JsonProcessingException {
    // given
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString);

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn("false");
    Task templatesTask = mock(Task.class);
    when(templatesTask.await()).thenReturn(new AttachmentTemplate[] {new AttachmentTemplate()});
    when(orchestrationContext.callActivity(
            eq(GET_ATTACHMENT_TEMPLATES_ACTIVITY), any(), any(), eq(AttachmentTemplate[].class)))
        .thenReturn(templatesTask);

    // when
    function.buildAttachmentAndSaveToken(orchestrationContext, executionContext);

    // then
    verifyNoInteractions(productService);
    verify(orchestrationContext, times(3)).callActivity(any(), any(), any(), any());
  }

  @Test
  void buildAttachmentAndSaveToken_noAttachments_invokeActivity() throws JsonProcessingException {
    // given
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(onboardingString2);

    Task templatesTask = mock(Task.class);
    when(templatesTask.await()).thenReturn(null);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(templatesTask);

    // when
    function.buildAttachmentAndSaveToken(orchestrationContext, executionContext);

    // then
    verifyNoInteractions(productService);
    Mockito.verify(orchestrationContext, times(1))
        .callActivity(eq(GET_ATTACHMENT_TEMPLATES_ACTIVITY), any(), any(), any());
  }

  @Test
  void getAttachmentTemplates_filtersByWorkflowTypeAndStatus() {
    when(productService.getValidProduct(anyString())).thenReturn(createDummyProduct());

    assertEquals(1, function.getAttachmentTemplates(onboardingString, executionContext).length);
    assertEquals(0, function.getAttachmentTemplates(onboardingString2, executionContext).length);
  }

  @Test
  void buildAttachment() {

    doNothing().when(service).createAttachment(any());

    function.buildAttachment(onboardingAttachmentString, executionContext);

    verify(service, times(1)).createAttachment(any());
  }

  @Test
  void saveTokenAttachment() {

    doNothing().when(service).saveTokenWithAttachment(any());

    function.saveTokenAttachment(onboardingAttachmentString, executionContext);

    verify(service, times(1)).saveTokenWithAttachment(any());
  }

  @Test
  void saveToken() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).saveTokenWithContract(any());

    function.saveToken(onboardingWorkflowString, executionContext);

    verify(service, times(1)).saveTokenWithContract(any());
  }

  @Test
  void sendMailRegistrationWithContract() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).sendMailRegistrationForContract(any());

    function.sendMailRegistrationForContract(onboardingWorkflowString, executionContext);

    verify(service, times(1)).sendMailRegistrationForContract(any());
  }

  @Test
  void sendMailRegistration() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).sendMailRegistration(any());

    function.sendMailRegistration(onboardingStringBase, executionContext);

    verify(service, times(1)).sendMailRegistration(any());
  }

  @Test
  void sendMailRegistrationForUser() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    // An email refused by user-ms does not stop the workflow
    when(service.sendMailRegistrationForUser(any())).thenReturn(false);

    function.sendMailRegistrationForUser(onboardingStringBase, executionContext);

    verify(service, times(1)).sendMailRegistrationForUser(any());
  }

  @Test
  void sendMailNotificationManagerInstitution() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    List<String> tenants = new ArrayList<>();
    doAnswer(invocation -> tenants.add(TenantContext.currentTenant()))
        .when(service).sendMailManagingInstitution(any());

    ManagingInstitutionSendEmail institutionSendEmail =
        ManagingInstitutionSendEmail.builder()
            .managingInstitutionId("id")
            .productId("productId")
            .onboardingInstitutionDescription("description")
            .userMailUuid("mailUuid")
            .tenantId("pnpg")
            .build();

    function.sendMailNotificationManagerInstitution(institutionSendEmail, executionContext);

    verify(service, times(1)).sendMailManagingInstitution(any());
    assertEquals(List.of("PNPG"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void sendMailNotificationManagerInstitution_failsClosedWithoutTenant() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    ManagingInstitutionSendEmail institutionSendEmail =
        ManagingInstitutionSendEmail.builder()
            .managingInstitutionId("id")
            .productId("productId")
            .onboardingInstitutionDescription("description")
            .userMailUuid("mailUuid")
            .build();

    assertThrows(
        IllegalArgumentException.class,
        () -> function.sendMailNotificationManagerInstitution(institutionSendEmail, executionContext));

    verify(service, never()).sendMailManagingInstitution(any());
  }

  @Test
  void sendMailRegistrationForUserRequester() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(service.sendMailRegistrationForUserRequester(any())).thenReturn(false);

    function.sendMailRegistrationForUserRequester(onboardingStringBase, executionContext);

    verify(service, times(1)).sendMailRegistrationForUserRequester(any());
  }


  @Test
  void sendMailRegistrationApprove() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).sendMailRegistrationApprove(any());

    function.sendMailRegistrationApprove(onboardingStringBase, executionContext);

    verify(service, times(1)).sendMailRegistrationApprove(any());
  }

  @Test
  void updateOnboardingExpiringDate() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).updateOnboardingExpiringDate(any());

    function.updateOnboardingExpiringDate(onboardingStringBase, executionContext);

    verify(service, times(1)).updateOnboardingExpiringDate(any());
  }

  @Test
  void getSigningConfiguration() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(productService.getValidProduct(any())).thenReturn(createDummyProduct());

    function.getSigningConfiguration(onboardingStringBase, executionContext);

    verify(productService, times(1)).getValidProduct(any());
  }

  @Test
  void getManagingInstitutions() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(productService.getValidProduct(any())).thenReturn(createDummyProduct());

    function.getManagingInstitutions(onboardingStringBase, executionContext);

    verify(productService, times(1)).getValidProduct(any());
  }

  @Test
  void getUserEmailUuid() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    List<String> tenants = new ArrayList<>();
    when(userService.findEmailByInstitutionAndProducts(any(), anyList()))
        .thenAnswer(
            invocation -> {
              tenants.add(TenantContext.currentTenant());
              return List.of(UserMail.builder().build());
            });
    ManagingInstitutionGetEmailRequest managingInstitutionEmailRequest =
          ManagingInstitutionGetEmailRequest.builder()
                  .managingInstitutionId("id")
                  .productId("productId")
                  .onboardingId("onboardingId")
                  .tenantId("AR")
                  .build();

    function.getUserEmailUuid(managingInstitutionEmailRequest, executionContext);

    verify(userService, times(1)).findEmailByInstitutionAndProducts(any(), any());
    assertEquals(List.of("AR"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void getUserEmailUuid_failsClosedWithoutTenant() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    ManagingInstitutionGetEmailRequest managingInstitutionEmailRequest =
          ManagingInstitutionGetEmailRequest.builder()
                  .managingInstitutionId("id")
                  .productId("productId")
                  .onboardingId("onboardingId")
                  .build();

    assertThrows(
        IllegalArgumentException.class,
        () -> function.getUserEmailUuid(managingInstitutionEmailRequest, executionContext));

    verify(userService, never()).findEmailByInstitutionAndProducts(any(), any());
  }

  @Test
  void sendMailOnboardingApprove() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).sendMailOnboardingApprove(any());

    function.sendMailOnboardingApprove(onboardingStringBase, executionContext);

    verify(service, times(1)).sendMailOnboardingApprove(any());
  }

  @Test
  void sendMailRegistrationWithContractWhenApprove() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(service).sendMailRegistrationForContractWhenApprove(any());

    function.sendMailRegistrationForContractWhenApprove(onboardingWorkflowString, executionContext);

    verify(service, times(1)).sendMailRegistrationForContractWhenApprove(any());
  }

  @Test
  void onboardingCompletionOrchestrator() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
        .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    verify(service, times(1))
        .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingRejectedOrchestrator() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REJECTED);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_REGISTRATION);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(2))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(SEND_MAIL_REJECTION_ACTIVITY, captorActivity.getAllValues().get(1));
  }

  @Test
  void usersPgOrchestrator_whenStatusPending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.USERS_PG);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(3))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(2));
  }

  @Test
  void usersPgOrchestrator_whenStatusRequest() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.USERS_PG);
    onboarding.setInstitution(new Institution());

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(1))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
  }

  @Test
  void createInstitutionAndPersistInstitutionId() {

    final String institutionId = "institutionId";
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.createInstitutionAndPersistInstitutionId(any()))
            .thenReturn(institutionId);

    String actualInstitutionId =
            function.createInstitutionAndPersistInstitutionId(onboardingStringBase, executionContext);

    assertEquals(institutionId, actualInstitutionId);
    verify(completionService, times(1)).createInstitutionAndPersistInstitutionId(any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"AR", "PNPG"})
  void resolveAggregatorInstitutionId(String tenant) {
    String input = onboardingStringBase.replace("\"AR\"", "\"" + tenant + "\"");
    when(completionService.resolveAggregatorInstitutionId(any()))
            .thenAnswer(invocation -> {
              Onboarding onboarding = invocation.getArgument(0);
              assertEquals("onboardingId", onboarding.getId());
              assertEquals(tenant, onboarding.getTenantId());
              assertEquals(tenant, TenantContext.currentTenant());
              return onboardingWithInstitutionIdString;
            });

    String result = function.resolveAggregatorInstitutionId(input, executionContext);

    assertEquals(onboardingWithInstitutionIdString, result);
    verify(completionService).resolveAggregatorInstitutionId(any());
    verify(telemetryService).trackFunction(
            eq(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY), anyString(), eq(SeverityLevel.Information),
            eq(Map.of("onboardingId", "onboardingId", "productId", "prod-test")));
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void rejectOutdatingOnboardings() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).rejectOutdatedOnboardings(any());

    function.rejectOutdatedOnboardings(onboardingStringBase, executionContext);

    verify(completionService, times(1)).rejectOutdatedOnboardings(any());
  }

  @Test
  void overridePendingOnboardings() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).overridePendingOnboardings(any());

    function.overridePendingOnboardings(onboardingStringBase, executionContext);

    verify(completionService, times(1)).overridePendingOnboardings(any());
  }

  @Test
  void createOnboarding() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).persistOnboarding(any());

    function.createOnboarding(onboardingStringBase, executionContext);

    verify(completionService, times(1)).persistOnboarding(any());
  }

  @Test
  void sendCompletedEmail() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).sendCompletedEmail(any());

    function.sendMailCompletion(onboardingWorkflowString, executionContext);

    verify(completionService, times(1)).sendCompletedEmail(any());
  }

  @Test
  void sendMailRejection() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).sendMailRejection(any());

    function.sendMailRejection(onboardingStringBase, executionContext);

    verify(completionService, times(1)).sendMailRejection(any());
  }

  @Test
  void createUsersOnboarding() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    doNothing().when(completionService).persistUsers(any());

    function.createOnboardedUsers(onboardingStringBase, executionContext);

    verify(completionService, times(1)).persistUsers(any());
  }

  @Test
  void createAggregateOnboardingRequest() {
    final String onboardingAggregateOrchestratorInputString =
        "{\"productId\":\"prod-io\", \"id\":\"onboardingId\", \"tenantId\":\"AR\"}";

    String onboardingId = "id";
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.createAggregateOnboardingRequest(any())).thenReturn(onboardingId);

    String response =
            function.createAggregateOnboardingRequest(
                    onboardingAggregateOrchestratorInputString, executionContext);

    Assertions.assertEquals(onboardingId, response);
    Mockito.verify(completionService, times(1)).createAggregateOnboardingRequest(any());
  }

  @Test
  void createDelegationForAggregation() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.createDelegation(any())).thenReturn("delegationId");

    String delegationId =
            function.createDelegationForAggregation(onboardingStringBase, executionContext);

    Assertions.assertEquals("delegationId", delegationId);
    verify(completionService, times(1)).createDelegation(any());
  }

  @Test
  void createDelegationForAggregationIncrement() {
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.existsDelegation(any())).thenReturn("true");

    String exists = function.existsDelegation(onboardingStringBase, executionContext);

    Assertions.assertEquals("true", exists);
    verify(completionService, times(1)).existsDelegation(any());
  }

  @Test
  void verifyOnboardingAggregate() {

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.verifyOnboardingAggregate(any())).thenReturn(onboardingWithoutInstitutionIdString);

    String onboardingAggregate = function.verifyOnboardingAggregate(onboardingStringBase, executionContext);

    Assertions.assertEquals(onboardingAggregate, onboardingWithoutInstitutionIdString);
    verify(completionService, times(1)).verifyOnboardingAggregate(any());
  }

  @Test
  void sendTestEmail() {
    @SuppressWarnings("unchecked")
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);

    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                    invocation -> {
                      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
                      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                              .status(status);
                    })
            .when(req)
            .createResponseBuilder(any(HttpStatus.class));

    doReturn(Map.of("X-Tenant-Id", "PNPG")).when(req).getHeaders();
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    List<String> tenants = new ArrayList<>();
    doAnswer(invocation -> tenants.add(TenantContext.requiredTenant()))
            .when(completionService).sendTestEmail();

    HttpResponseMessage response = function.sendTestEmail(req, executionContext);

    assertEquals(HttpStatus.OK.value(), response.getStatusCode());
    assertEquals(List.of("PNPG"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void sendTestEmailRejectsAnUnknownTenant() {
    @SuppressWarnings("unchecked")
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doAnswer(
            (Answer<HttpResponseMessage.Builder>)
                    invocation -> new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
                            .status((HttpStatus) invocation.getArguments()[0]))
            .when(req)
            .createResponseBuilder(any(HttpStatus.class));
    doReturn(Map.of("X-Tenant-Id", "UNKNOWN")).when(req).getHeaders();
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());

    HttpResponseMessage response = function.sendTestEmail(req, executionContext);

    assertEquals(HttpStatus.BAD_REQUEST.value(), response.getStatusCode());
    verify(completionService, never()).sendTestEmail();
  }

  @Test
  void createAggregatesCsvSuccess() {
    DocumentContentControllerApi.UploadAggregatesCsvMultipartForm request =
            new DocumentContentControllerApi.UploadAggregatesCsvMultipartForm();

    when(contractService.requestUploadAggregatesCsv(any())).thenReturn(request);
    when(documentService.uploadAggregatesCsv(any())).thenReturn(Response.ok().build());

    function.createAggregatesCsv(onboardingWorkflowString, executionContext);

    verify(contractService, times(1)).requestUploadAggregatesCsv(any());
    verify(documentService, times(1)).uploadAggregatesCsv(same(request));
  }

  @Test
  void createAggregatesCsvFailsOnNullResponse() {
    DocumentContentControllerApi.UploadAggregatesCsvMultipartForm request =
            new DocumentContentControllerApi.UploadAggregatesCsvMultipartForm();

    when(contractService.requestUploadAggregatesCsv(any())).thenReturn(request);
    when(documentService.uploadAggregatesCsv(any()))
            .thenReturn(null);

    Assertions.assertThrows(
            GenericOnboardingException.class,
            () -> function.createAggregatesCsv(onboardingWorkflowString, executionContext));

    verify(contractService, times(1)).requestUploadAggregatesCsv(any());
    verify(documentService, times(1)).uploadAggregatesCsv(same(request));
  }

  @Test
  void createAggregatesCsvFailsOnServerError() {
    DocumentContentControllerApi.UploadAggregatesCsvMultipartForm request =
            new DocumentContentControllerApi.UploadAggregatesCsvMultipartForm();

    when(contractService.requestUploadAggregatesCsv(any())).thenReturn(request);
    when(documentService.uploadAggregatesCsv(any()))
            .thenReturn(Response.status(500).build());

    Assertions.assertThrows(
            GenericOnboardingException.class,
            () -> function.createAggregatesCsv(onboardingWorkflowString, executionContext));

    verify(contractService, times(1)).requestUploadAggregatesCsv(any());
    verify(documentService, times(1)).uploadAggregatesCsv(same(request));
  }

  @Test
  void retrieveAggregates() {
    List<DelegationResponse> delegationResponseList = new ArrayList<>();
    DelegationResponse delegationResponse = new DelegationResponse();
    delegationResponse.setId("id");
    delegationResponse.setInstitutionId("institutionId");
    delegationResponseList.add(delegationResponse);

    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
    when(completionService.retrieveAggregates(any())).thenReturn(delegationResponseList);

    String delegationsList = function.retrieveAggregates(onboardingStringBase, executionContext);

    Assertions.assertEquals(
            Utils.getDelegationResponseListString(objectMapper, delegationResponseList),
            delegationsList);
    verify(completionService, times(1)).retrieveAggregates(any());
  }

  @Test
  void onboardingOrchestratorUsersEaPending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.USERS_EA);

    List<DelegationResponse> delegationResponseList = new ArrayList<>();
    DelegationResponse delegationResponse = new DelegationResponse();
    delegationResponse.setId("id");
    delegationResponseList.add(delegationResponse);
    delegationResponseList.add(delegationResponse);

    TaskOrchestrationContext orchestrationContext =
            mockTaskOrchestrationContextForUsersEa(onboarding, delegationResponseList);
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));

    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(RETRIEVE_AGGREGATES_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(5));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(6));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);
  }

  @Test
  void onboardingsOrchestratorForApproveGpu() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_GPU);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(2))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));

    assertEquals(SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY, captorActivity.getAllValues().get(1));

    verify(orchestrationContext, times(1))
            .callSubOrchestrator(eq(BUILD_ATTACHMENTS_SAVE_TOKENS_ACTIVITY), any(), any());

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.TOBEVALIDATED);
  }

  @Test
  void onboardingsOrchestratorForApproveGpuWhenIsPending() {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setInstitution(new Institution());
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_GPU);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));
    assertEquals(OVERRIDE_PENDING_ONBOARDINGS, captorActivity.getAllValues().get(6));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingsOrchestratorForApproveGpuWhenToBeValidated() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.TOBEVALIDATED);
    onboarding.setWorkflowType(WorkflowType.FOR_APPROVE_GPU);
    onboarding.setUsers(users);
    onboarding.setProcessedByUserUid("approver-uid");

    UserRequester userRequester = UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(7))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY, captorActivity.getAllValues().get(3));
    assertEquals(UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(5));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(6));

    verify(service, times(1))
            .updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingsOrchestratorForImportOfAggregator() {
    // given
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.IMPORT_AGGREGATION);
    Institution institution = new Institution();
    institution.setId("id");
    onboarding.setInstitution(institution);

    List<AggregateInstitution> aggregateInstitutions = new ArrayList<>();
    AggregateInstitution aggregateInstitution = new AggregateInstitution();
    aggregateInstitution.setDescription("description");
    aggregateInstitutions.add(aggregateInstitution);
    onboarding.setAggregates(aggregateInstitutions);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> verifyTask = mockTaskWithValue(onboardingWithoutInstitutionIdString);
    when(orchestrationContext.callActivity(eq(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY), any(), eq(String.class)))
            .thenReturn(verifyTask);
    // when
    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    // then
    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> captorActivitySubOrchestrator = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    verify(orchestrationContext, times(1))
            .callSubOrchestrator(captorActivitySubOrchestrator.capture(), any(), any());

    assertEquals(CREATE_INSTITUTION_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(CREATE_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(2));
    assertEquals(STORE_ONBOARDING_ACTIVATEDAT, captorActivity.getAllValues().get(3));
    assertEquals(CREATE_USERS_ACTIVITY, captorActivity.getAllValues().get(4));
    // With the new batch orchestrator, we call ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR
    assertEquals(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR, captorActivitySubOrchestrator.getAllValues().get(0));
    assertEquals(SEND_MAIL_COMPLETION_ACTIVITY, captorActivity.getAllValues().get(5));

  }

  @Test
  void onboardingOrchestratorContractWithCounterSignature_whenStatusRequest() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.REQUEST);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    UserRequester userRequester =
        UserRequester.builder()
            .userRequestUid(UUID.randomUUID().toString())
            .userMailUuid(UUID.randomUUID().toString())
            .build();
    onboarding.setUserRequester(userRequester);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(6))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(BUILD_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(1));
    assertEquals(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME, captorActivity.getAllValues().get(2));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_CONTRACT, captorActivity.getAllValues().get(3));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER, captorActivity.getAllValues().get(4));
    assertEquals(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER, captorActivity.getAllValues().get(5));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING);
  }

  @Test
  void onboardingOrchestratorContractWithCounterSignature_whenStatusPendingInReview_nextStatusIsPendingInReview() {
    // Scenario: onboarding is already PENDING_IN_REVIEW but signing step is still lower than required
    // so executePendingInReviewState should notify managing institution(s) and return Optional.empty()
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING_IN_REVIEW);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    SigningConfiguration signingConfiguration = new SigningConfiguration();
    // required signatures greater than current signing step (latestDocumentString has signingStep = 1)
    signingConfiguration.setRequiredSignatures(3);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> getLatestDocumentTask = mockTaskWithValue(latestDocumentString);
    when(orchestrationContext.callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getLatestDocumentTask);
    Task<SigningConfiguration> getSigningConfigurationActivity = mockTaskWithValue(signingConfiguration);
    when(orchestrationContext.callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class)))
            .thenReturn(getSigningConfigurationActivity);

    ManagingInstitution managingInstitution = new ManagingInstitution();
    managingInstitution.setInstitutionId("inst-123");
    managingInstitution.setDescription("Managing Institution");
    managingInstitution.setSigningStep(2);
    ManagingInstitution[] managingInstitutions = new ManagingInstitution[] { managingInstitution };
    Task<ManagingInstitution[]> getManagingInstitutionTask = mockTaskWithValue(managingInstitutions);
    when(orchestrationContext.callActivity(eq(GET_MANAGING_INSTITUTION_ACTIVITY), any(), any(), eq(ManagingInstitution[].class)))
            .thenReturn(getManagingInstitutionTask);

    String emailsJson = Utils.getEmailListString(objectMapper, List.of(UserMail.builder().build()));
    Task<String> getUserEmailUuidTask = mockTaskWithValue(emailsJson);
    when(orchestrationContext.callActivity(eq(GET_USER_EMAIL_UUID_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getUserEmailUuidTask);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    // verify the executor called the activities needed to decide and notify managing institution
    verify(orchestrationContext).callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class));
    verify(orchestrationContext).callActivity(eq(GET_MANAGING_INSTITUTION_ACTIVITY), any(), any(), eq(ManagingInstitution[].class));
    verify(orchestrationContext).callActivity(
        eq(GET_USER_EMAIL_UUID_ACTIVITY),
        argThat(request -> request instanceof ManagingInstitutionGetEmailRequest emailRequest
            && "AR".equals(emailRequest.getTenantId())),
        any(),
        eq(String.class));
    verify(orchestrationContext).callActivity(
        eq(SEND_MAIL_NOTIFICATION_MANAGING_INSTITUTION),
        argThat(request -> request instanceof ManagingInstitutionSendEmail sendEmail
            && "AR".equals(sendEmail.getTenantId())),
        any(),
        eq(String.class));

    // since executePendingInReviewState should return Optional.empty(), onboarding status must NOT be updated
    verify(service, times(0)).updateOnboardingStatus(eq(onboarding.getId()), any(), any());
  }

  @Test
  void onboardingOrchestratorContractWithCounterSignature_executePendingInReviewState_whenCompletionCalled() {
    // Scenario: signing step is >= required signatures so onboardingCompletionActivity must be executed
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING_IN_REVIEW);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    SigningConfiguration signingConfiguration = new SigningConfiguration();
    // latestDocumentString has signingStep = 1; set requiredSignatures = 1 so condition is false
    signingConfiguration.setRequiredSignatures(1);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> getLatestDocumentTask = mockTaskWithValue(latestDocumentString);
    when(orchestrationContext.callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getLatestDocumentTask);
    Task<SigningConfiguration> getSigningConfigurationActivity = mockTaskWithValue(signingConfiguration);
    when(orchestrationContext.callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class)))
            .thenReturn(getSigningConfigurationActivity);

    // Stub create institution/onboarding/users/completion activities used by onboardingCompletionActivity
    Task<String> overridePendingTask = mockTaskWithValue("overridden");
    when(orchestrationContext.callActivity(eq(OVERRIDE_PENDING_ONBOARDINGS), any(), any(), eq(String.class)))
            .thenReturn(overridePendingTask);
    Task<String> createInstitutionTask = mockTaskWithValue("inst-001");
    when(orchestrationContext.callActivity(eq(CREATE_INSTITUTION_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(createInstitutionTask);
    Task<String> createOnboardingTask = mockTaskWithValue("onb-with-inst");
    when(orchestrationContext.callActivity(eq(CREATE_ONBOARDING_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(createOnboardingTask);
    Task<String> storeActivatedAtTask = mockTaskWithValue("ok");
    when(orchestrationContext.callActivity(eq(STORE_ONBOARDING_ACTIVATEDAT), any(), any(), eq(String.class)))
            .thenReturn(storeActivatedAtTask);
    Task<String> createUsersTask = mockTaskWithValue("users-created");
    when(orchestrationContext.callActivity(eq(CREATE_USERS_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(createUsersTask);
    Task<String> sendMailCompletionTask = mockTaskWithValue("sent");
    when(orchestrationContext.callActivity(eq(SEND_MAIL_COMPLETION_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(sendMailCompletionTask);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    // Verify completion activities were invoked
    verify(orchestrationContext).callActivity(eq(OVERRIDE_PENDING_ONBOARDINGS), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(CREATE_INSTITUTION_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(CREATE_ONBOARDING_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(STORE_ONBOARDING_ACTIVATEDAT), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(CREATE_USERS_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(SEND_MAIL_COMPLETION_ACTIVITY), any(), any(), eq(String.class));

    // Since onboardingCompletionActivity returns COMPLETED, onboarding status must be updated
    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.COMPLETED);
  }

  @Test
  void onboardingOrchestratorContractWithCounterSignature_whenStatusPending_nextStatusIsPending() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    SigningConfiguration signingConfiguration = new SigningConfiguration();
    signingConfiguration.setRequiredSignatures(3);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> getLatestDocumentTask = mockTaskWithValue(latestDocumentString);
    when(orchestrationContext.callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getLatestDocumentTask);
    Task<SigningConfiguration> getSigningConfigurationActivity = mockTaskWithValue(signingConfiguration);
    when(orchestrationContext.callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class)))
            .thenReturn(getSigningConfigurationActivity);
    ManagingInstitution managingInstitution = new ManagingInstitution();
    managingInstitution.setInstitutionId("inst-123");
    ManagingInstitution[] managingInstitutions = new ManagingInstitution[] { managingInstitution };
    Task<ManagingInstitution[]> getManagingInstitutionTask = mockTaskWithValue(managingInstitutions);
    when(orchestrationContext.callActivity(eq(GET_MANAGING_INSTITUTION_ACTIVITY), any(), any(), eq(ManagingInstitution[].class)))
            .thenReturn(getManagingInstitutionTask);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    ArgumentCaptor<String> captorActivity = ArgumentCaptor.forClass(String.class);
    verify(orchestrationContext, times(4))
            .callActivity(captorActivity.capture(), any(), any(), any());
    assertEquals(GET_ONBOARDING_ACTIVITY, captorActivity.getAllValues().get(0));
    assertEquals(GET_LATEST_DOCUMENT_ACTIVITY, captorActivity.getAllValues().get(1));
    assertEquals(GET_SIGNING_CONFIGURATION_ACTIVITY, captorActivity.getAllValues().get(2));

    verify(service, times(0)).updateOnboardingStatus(eq(onboarding.getId()), any(), any());
  }

  @Test
  void onboardingOrchestratorContractWithCounterSignature_whenStatusPending_nextStatusIsPendingInReview() {
    Onboarding onboarding = new Onboarding();
    List<User> users = new ArrayList<>();
    User user = new User();
    users.add(user);
    onboarding.setId("onboardingId");
    onboarding.setStatus(OnboardingStatus.PENDING);
    onboarding.setWorkflowType(WorkflowType.CONTRACT_WITH_COUNTERSIGNATURE);
    onboarding.setUsers(users);
    onboarding.setInstitution(new Institution());

    SigningConfiguration signingConfiguration = new SigningConfiguration();
    signingConfiguration.setRequiredSignatures(2);

    TaskOrchestrationContext orchestrationContext = mockTaskOrchestrationContext(onboarding);
    Task<String> getLatestDocumentTask = mockTaskWithValue(latestDocumentString);
    when(orchestrationContext.callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getLatestDocumentTask);
    Task<SigningConfiguration> getSigningConfigurationActivity = mockTaskWithValue(signingConfiguration);
    when(orchestrationContext.callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class)))
            .thenReturn(getSigningConfigurationActivity);

    ManagingInstitution managingInstitution = new ManagingInstitution();
    managingInstitution.setInstitutionId("inst-123");
    managingInstitution.setDescription("Managing Institution");
    managingInstitution.setSigningStep(2);
    ManagingInstitution[] managingInstitutions = new ManagingInstitution[] { managingInstitution };
    Task<ManagingInstitution[]> getManagingInstitutionTask = mockTaskWithValue(managingInstitutions);
    when(orchestrationContext.callActivity(eq(GET_MANAGING_INSTITUTION_ACTIVITY), any(), any(), eq(ManagingInstitution[].class)))
            .thenReturn(getManagingInstitutionTask);

    String emailsJson = Utils.getEmailListString(objectMapper, List.of(UserMail.builder().build()));
    Task<String> getUserEmailUuidTask = mockTaskWithValue(emailsJson);
    when(orchestrationContext.callActivity(eq(GET_USER_EMAIL_UUID_ACTIVITY), any(), any(), eq(String.class)))
            .thenReturn(getUserEmailUuidTask);

    function.onboardingsOrchestrator(orchestrationContext, executionContext);

    verify(orchestrationContext).callActivity(eq(GET_LATEST_DOCUMENT_ACTIVITY), any(), any(), eq(String.class));
    verify(orchestrationContext).callActivity(eq(GET_SIGNING_CONFIGURATION_ACTIVITY), any(), any(), eq(SigningConfiguration.class));
    verify(orchestrationContext).callActivity(eq(GET_MANAGING_INSTITUTION_ACTIVITY), any(), any(), eq(ManagingInstitution[].class));
    verify(orchestrationContext).callActivity(eq(GET_USER_EMAIL_UUID_ACTIVITY), any(), any(), eq(String.class));

    verify(service, times(1)).updateOnboardingStatus(onboarding.getId(), onboarding.getStatus(), OnboardingStatus.PENDING_IN_REVIEW);
  }

  private ProductResponse createDummyProduct() {
    ProductResponse product = new ProductResponse();
    product.setTitle("Title");
    product.setProductId("test");
    product.setContracts(List.of(createContract(OnboardingType.INSTITUTION, ContractType.CONTRACT),
        createContract(OnboardingType.INSTITUTION, ContractType.ATTACHMENT),
        createContract(OnboardingType.USER, ContractType.CONTRACT)));
    SigningConfiguration signingConfiguration = new SigningConfiguration();
    signingConfiguration.setRequiredSignatures(1);
    product.setSigningConfiguration(signingConfiguration);
    product.setManagingInstitutions(List.of(createDummyManagingInstitution()));

    return product;
  }

  @SuppressWarnings("unchecked")
  private <T> Task<T> mockTaskWithValue(T value) {
    Task<T> task = mock(Task.class);
    try {
      when(task.await()).thenReturn(value);
    } catch (Exception e) {
      fail("Failed mocking task.await(): " + e.getMessage());
    }
    return task;
  }

  private static ContractTemplateConfig createContract(OnboardingType onboardingType, ContractType contractType) {
    ContractTemplateConfig config = new ContractTemplateConfig();
    config.setOnboardingType(onboardingType);
    config.setInstitutionType(org.openapi.quarkus.product_json.model.InstitutionType.DEFAULT);
    config.setContractType(contractType);
    config.setEnabled(true);
    config.setPath(contractType == ContractType.ATTACHMENT ? "path" : "example");
    config.setVersion("version");
    config.setName("attachment");
    config.setWorkflowState(OnboardingStatus.REQUEST.name());
    config.setWorkflowType(List.of(org.openapi.quarkus.product_json.model.WorkflowType.FOR_APPROVE));
    return config;
  }

  private static ManagingInstitution createDummyManagingInstitution() {
      ManagingInstitution managingInstitution = new ManagingInstitution();
      managingInstitution.setInstitutionId("inst-123");
      managingInstitution.setDescription("Managing Institution");
      return managingInstitution;
  }


  @Test
  void retryHandler_shouldReplicateRetryPolicyBackoff() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    Task<Void> timer = mock(Task.class);
    when(orchestrationContext.createTimer(any(Duration.class))).thenReturn(timer);
    RetryContext retryContext = retryContext(orchestrationContext, 2, "java.lang.RuntimeException", "boom", null);

    assertTrue(OnboardingFunctions.retryHandler(retryConfig()).handle(retryContext));
    // same delay as RetryPolicy: firstRetryInterval * backoffCoefficient ^ attempt
    verify(orchestrationContext).createTimer(Duration.ofSeconds(5 * 5 * 5));
  }

  @Test
  void retryHandler_shouldStopAfterMaxAttempts() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    RetryContext retryContext = retryContext(orchestrationContext, 5, "java.lang.RuntimeException", "boom", null);

    assertFalse(OnboardingFunctions.retryHandler(retryConfig()).handle(retryContext));
    verify(orchestrationContext, never()).createTimer(any(Duration.class));
  }

  @ParameterizedTest
  @ValueSource(strings = {"errorType", "errorMessage", "stackTrace"})
  void retryHandler_shouldNotRetryNonRetryableRestClientErrors(String markerPosition) {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    String type = NonRetryableRestClientException.class.getName();
    RetryContext retryContext =
        retryContext(
            orchestrationContext,
            1,
            "errorType".equals(markerPosition) ? type : "Microsoft.Azure.WebJobs.Host.FunctionInvocationException",
            "errorMessage".equals(markerPosition) ? "Exception: NonRetryableRestClientException: HTTP 400" : "failed",
            "stackTrace".equals(markerPosition) ? "Caused by: " + type + ": HTTP 400" : null);

    assertFalse(OnboardingFunctions.retryHandler(retryConfig()).handle(retryContext));
    verify(orchestrationContext, never()).createTimer(any(Duration.class));
  }

  private static RetryPolicyConfig retryConfig() {
    RetryPolicyConfig config = mock(RetryPolicyConfig.class);
    when(config.maxAttempts()).thenReturn(5);
    when(config.firstRetryInterval()).thenReturn(5L);
    when(config.backoffCoefficient()).thenReturn(5.0);
    return config;
  }

  private static RetryContext retryContext(
      TaskOrchestrationContext orchestrationContext, int attempt, String errorType, String errorMessage, String stackTrace) {
    try {
      var failureCtor = FailureDetails.class.getDeclaredConstructor(String.class, String.class, String.class, boolean.class);
      failureCtor.setAccessible(true);
      var retryCtor = RetryContext.class.getDeclaredConstructor(
          TaskOrchestrationContext.class, int.class, FailureDetails.class, Duration.class);
      retryCtor.setAccessible(true);
      return retryCtor.newInstance(
          orchestrationContext, attempt, failureCtor.newInstance(errorType, errorMessage, stackTrace, false), Duration.ZERO);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(e);
    }
  }
}
