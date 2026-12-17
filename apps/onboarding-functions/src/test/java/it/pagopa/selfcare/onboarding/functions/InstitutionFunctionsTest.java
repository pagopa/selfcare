package it.pagopa.selfcare.onboarding.functions;

import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.DELETE_INSTITUTION_ONBOARDING_ACTIVITY_NAME;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.DELETE_TOKEN_CONTRACT_ACTIVITY_NAME;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.DELETE_USER_ONBOARDING_ACTIVITY_NAME;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.GET_CONTRACT_UPDATE_ONBOARDING_IDS_ACTIVITY;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.SEND_MAIL_DELETE_ACTIVITY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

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
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.*;
import jakarta.inject.Inject;

import java.util.*;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;

/**
 * Unit test for Institution Function class.
 */
@QuarkusTest
public class InstitutionFunctionsTest {

  @Inject
  InstitutionFunctions function;

  @InjectMock
  InstitutionService institutionService;

  @InjectMock
  OnboardingService onboardingService;

  @InjectMock
  UserService userService;

  @InjectMock
  HttpJwtValidator httpJwtValidator;

  @BeforeEach
  void allowAuthenticatedRequests() {
    when(httpJwtValidator.authenticate(any(), any(), org.mockito.ArgumentMatchers.anyString()))
        .thenReturn(
            HttpAuthorization.authorized(
                new CallerIdentity("requester-id", "SPID", null, null, null, null, null)));
  }

  final String institutionUserFilters = "{\"userId\":\"userId\",\"productId\":\"productId\",\"institutionId\":\"institutionId\",\"tenantId\":\"ar\"}";
  final String institutionUserFiltersWithoutTenant = "{\"userId\":\"userId\",\"productId\":\"productId\",\"institutionId\":\"institutionId\"}";

  static ExecutionContext executionContext;

  static {
    executionContext = mock(ExecutionContext.class);
    when(executionContext.getLogger()).thenReturn(Logger.getGlobal());
  }

  @Test
  void deleteInstitutionAndUser_validRequest_returnsAccepted() {
    // given
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Map.of("x-selfcare-uid", "requester-id", "x-tenant-id", "pnpg")).when(req).getHeaders();

    final Map<String, String> queryParams = new HashMap<>();
    final String onboardingId = "onboardingId";
    queryParams.put("onboardingId", onboardingId);
    doReturn(queryParams).when(req).getQueryParameters();

    doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
    }).when(req).createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    final DurableClientContext durableContext = mock(DurableClientContext.class);
    final DurableTaskClient client = mock(DurableTaskClient.class);
    final String instanceId = "instanceId123";

    doReturn(client).when(durableContext).getClient();
    doReturn(instanceId)
      .when(client)
      .scheduleNewOrchestrationInstance(eq("DeleteInstitutionAndUserOnboarding"), any(Object.class));
    when(durableContext.createCheckStatusResponse(any(), any()))
      .thenReturn(
        new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
          .status(HttpStatus.ACCEPTED)
          .build());

    // when
    HttpResponseMessage responseMessage =
      function.deleteInstitutionAndUserTrigger(req, durableContext, executionContext);

    // then
    verify(client).close();
    assertEquals(HttpStatus.ACCEPTED.value(), responseMessage.getStatusCode());
    verify(client)
      .scheduleNewOrchestrationInstance(
        "DeleteInstitutionAndUserOnboarding",
        "{\"onboardingId\":\"onboardingId\",\"tenantId\":\"PNPG\"}");
  }

  @Test
  void deleteInstitutionAndUser_missingTenant_returnsBadRequest() {
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();
    doReturn(Map.of("onboardingId", "onboardingId")).when(req).getQueryParameters();
    doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
    }).when(req).createResponseBuilder(any(HttpStatus.class));
    final DurableClientContext durableContext = mock(DurableClientContext.class);

    HttpResponseMessage responseMessage =
      function.deleteInstitutionAndUserTrigger(req, durableContext, executionContext);

    assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    verifyNoInteractions(durableContext);
  }

  @Test
  void deleteInstitutionAndUser_emptyRequest_returnsBadRequest() {
    // given
    final HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    doReturn(Map.of("x-selfcare-uid", "requester-id")).when(req).getHeaders();
    final Map<String, String> queryParams = new HashMap<>();
    doReturn(queryParams).when(req).getQueryParameters();

    doAnswer((Answer<HttpResponseMessage.Builder>) invocation -> {
      HttpStatus status = (HttpStatus) invocation.getArguments()[0];
      return new HttpResponseMessageMock.HttpResponseMessageBuilderMock().status(status);
    }).when(req).createResponseBuilder(any(HttpStatus.class));

    final ExecutionContext context = mock(ExecutionContext.class);
    doReturn(Logger.getGlobal()).when(context).getLogger();

    final DurableClientContext durableContext = mock(DurableClientContext.class);

    // when
    HttpResponseMessage responseMessage =
      function.deleteInstitutionAndUserTrigger(req, durableContext, context);

    // then
    assertEquals(HttpStatus.BAD_REQUEST.value(), responseMessage.getStatusCode());
    assertEquals("onboardingId can't be null or empty", responseMessage.getBody());
  }

  @Test
  void deleteInstitutionAndUser_missingRequester_doesNotStartOrchestration() {
    // given
    HttpRequestMessage<Optional<String>> req = mock(HttpRequestMessage.class);
    when(req.getHeaders()).thenReturn(Map.of());
    when(req.createResponseBuilder(HttpStatus.BAD_REQUEST))
      .thenReturn(
        new HttpResponseMessageMock.HttpResponseMessageBuilderMock()
          .status(HttpStatus.BAD_REQUEST));
    DurableClientContext durableContext = mock(DurableClientContext.class);

    // when
    HttpResponseMessage response =
      function.deleteInstitutionAndUserTrigger(req, durableContext, executionContext);

    // then
    assertEquals(HttpStatus.BAD_REQUEST.value(), response.getStatusCode());
    verifyNoInteractions(durableContext);
  }

  @Test
  void deleteInstitutionAndUser_invokeActivity() throws JsonProcessingException {
    // given
    final String onboardingId = "onboardingId";
    final String productId = "productId";
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput(onboardingId, "PNPG"));

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn("false");
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    Onboarding onboarding = new Onboarding();
    onboarding.setId(onboardingId);
    Institution institution = new Institution();
    institution.setId("institutionId");
    onboarding.setInstitution(institution);
    onboarding.setProductId(productId);
    onboarding.setTenantId("PNPG");
    User user = new User();
    user.setId("userId");
    onboarding.setUsers(List.of(user));
    List<String> readTenants = new ArrayList<>();
    when(onboardingService.getOnboarding(onboardingId)).thenAnswer(invocation -> {
      readTenants.add(TenantContext.currentTenant());
      return Optional.of(onboarding);
    });
    mockContractUpdateIds(orchestrationContext, "[]");

    // when
    function.deleteInstitutionAndUserOnboarding(orchestrationContext, executionContext);

    // then
    verify(orchestrationContext, times(7)).callActivity(any(), any(), any(), any());
    verify(orchestrationContext).callActivity(eq(REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY), any(), any(), any());
    ArgumentCaptor<Object> institutionPayload = ArgumentCaptor.forClass(Object.class);
    verify(orchestrationContext)
        .callActivity(eq(DELETE_INSTITUTION_ONBOARDING_ACTIVITY_NAME), institutionPayload.capture(), any(), any());
    assertTrue(institutionPayload.getValue().toString().contains("\"tenantId\":\"PNPG\""));
    ArgumentCaptor<Object> userPayload = ArgumentCaptor.forClass(Object.class);
    verify(orchestrationContext)
        .callActivity(eq(DELETE_USER_ONBOARDING_ACTIVITY_NAME), userPayload.capture(), any(), any());
    assertTrue(userPayload.getValue().toString().contains("\"tenantId\":\"PNPG\""));
    verify(orchestrationContext)
        .callActivity(
            eq(SEND_MAIL_DELETE_ACTIVITY),
            eq("{\"value\":\"onboardingId\",\"tenantId\":\"PNPG\"}"),
            any(),
            any());
    assertEquals(List.of("PNPG"), readTenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void deleteInstitutionAndUser_onboardingWithoutTenant_usesInputTenant() throws JsonProcessingException {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput("onboardingId", "AR"));
    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(onboardingService.getOnboarding("onboardingId")).thenReturn(Optional.of(onboarding(null)));
    mockContractUpdateIds(orchestrationContext, "[]");

    function.deleteInstitutionAndUserOnboarding(orchestrationContext, executionContext);

    ArgumentCaptor<Object> userPayload = ArgumentCaptor.forClass(Object.class);
    verify(orchestrationContext)
        .callActivity(eq(DELETE_USER_ONBOARDING_ACTIVITY_NAME), userPayload.capture(), any(), any());
    assertTrue(userPayload.getValue().toString().contains("\"tenantId\":\"AR\""));
  }

  @Test
  void deleteInstitutionAndUser_conflictingTenant_doesNotDelete() {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput("onboardingId", "AR"));
    when(onboardingService.getOnboarding("onboardingId")).thenReturn(Optional.of(onboarding("PNPG")));

    assertThrows(
        IllegalArgumentException.class,
        () -> function.deleteInstitutionAndUserOnboarding(orchestrationContext, executionContext));
    verify(orchestrationContext, never()).callActivity(any(), any(), any(), any());
  }

  private static String orchestrationInput(String onboardingId, String tenantId) {
    return "{\"onboardingId\":\"" + onboardingId + "\",\"tenantId\":\"" + tenantId + "\"}";
  }

  private static Onboarding onboarding(String tenantId) {
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    Institution institution = new Institution();
    institution.setId("institutionId");
    onboarding.setInstitution(institution);
    onboarding.setProductId("productId");
    onboarding.setTenantId(tenantId);
    return onboarding;
  }

  @Test
  void deleteInstitutionAndUser_deletesContractUpdatesTokens() throws JsonProcessingException {
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput("onboardingId", "AR"));
    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    Onboarding onboarding = new Onboarding();
    onboarding.setId("onboardingId");
    Institution institution = new Institution();
    institution.setId("institutionId");
    onboarding.setInstitution(institution);
    onboarding.setProductId("productId");
    onboarding.setTenantId("AR");
    when(onboardingService.getOnboarding("onboardingId")).thenReturn(Optional.of(onboarding));
    mockContractUpdateIds(orchestrationContext, "[\"update1\",\"update2\"]");

    function.deleteInstitutionAndUserOnboarding(orchestrationContext, executionContext);

    ArgumentCaptor<Object> tokenPayload = ArgumentCaptor.forClass(Object.class);
    Mockito.verify(orchestrationContext, times(3))
        .callActivity(eq(DELETE_TOKEN_CONTRACT_ACTIVITY_NAME), tokenPayload.capture(), any(), any());
    List<Object> payloads = tokenPayload.getAllValues();
    assertTrue(payloads.get(0).toString().contains("\"value\":\"onboardingId\""));
    assertTrue(payloads.get(1).toString().contains("\"value\":\"update1\""));
    assertTrue(payloads.get(2).toString().contains("\"value\":\"update2\""));
    Mockito.verify(orchestrationContext).callActivity(eq(REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY), any(), any(), any());
  }

  @Test
  void getContractUpdateOnboardingIds() throws JsonProcessingException {
    when(onboardingService.findContractUpdateIdsWithContract("onboardingId")).thenReturn(List.of("update1"));

    String result = function.getContractUpdateOnboardingIds(
        "{\"value\":\"onboardingId\",\"tenantId\":\"AR\"}", executionContext);

    assertEquals("[\"update1\"]", result);
  }

  @Test
  void rejectPendingContractUpdates() throws JsonProcessingException {
    function.rejectPendingContractUpdates("{\"value\":\"onboardingId\",\"tenantId\":\"AR\"}", executionContext);

    verify(onboardingService).rejectPendingContractUpdates("onboardingId");
  }

  private static void mockContractUpdateIds(TaskOrchestrationContext orchestrationContext, String ids) {
    Task idsTask = mock(Task.class);
    when(idsTask.await()).thenReturn(ids);
    when(orchestrationContext.callActivity(eq(GET_CONTRACT_UPDATE_ONBOARDING_IDS_ACTIVITY), any(), any(), any()))
        .thenReturn(idsTask);
  }

  @Test
  void deleteInstitutionAndUser_error() {
    // given
    final String onboardingId = "onboardingId";
    TaskOrchestrationContext orchestrationContext = mock(TaskOrchestrationContext.class);
    when(orchestrationContext.getInput(String.class)).thenReturn(orchestrationInput(onboardingId, "AR"));

    Task task = mock(Task.class);
    when(orchestrationContext.callActivity(any(), any(), any(), any())).thenReturn(task);
    when(task.await()).thenReturn("false");
    when(orchestrationContext.allOf(anyList())).thenReturn(task);
    when(onboardingService.getOnboarding(onboardingId)).thenReturn(Optional.empty());

    assertThrows(
      ResourceNotFoundException.class,
      () -> function.deleteInstitutionAndUserOnboarding(orchestrationContext, executionContext));

  }

  @Test
  void deleteInstitution() throws JsonProcessingException {
    List<String> tenants = new ArrayList<>();
    doAnswer(invocation -> tenants.add(TenantContext.currentTenant()))
        .when(institutionService).deleteByIdAndProductId(any(), any());

    function.deleteInstitutionOnboarding(institutionUserFilters, executionContext);

    verify(institutionService, times(1)).deleteByIdAndProductId("institutionId", "productId");
    assertEquals(List.of("AR"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void deleteInstitution_failsClosedWithoutTenant() {
    assertThrows(
        IllegalArgumentException.class,
        () -> function.deleteInstitutionOnboarding(institutionUserFiltersWithoutTenant, executionContext));

    verify(institutionService, never()).deleteByIdAndProductId(any(), any());
  }

  @Test
  void deleteUser() throws JsonProcessingException {
    List<String> tenants = new ArrayList<>();
    doAnswer(invocation -> tenants.add(TenantContext.currentTenant()))
        .when(userService).deleteByIdAndInstitutionIdAndProductId(any(), any());

    function.deleteUserOnboarding(institutionUserFilters, executionContext);

    verify(userService, times(1)).deleteByIdAndInstitutionIdAndProductId("institutionId", "productId");
    assertEquals(List.of("AR"), tenants);
    assertNull(TenantContext.currentTenant());
  }

  @Test
  void deleteUser_failsClosedWithoutTenant() {
    assertThrows(
        IllegalArgumentException.class,
        () -> function.deleteUserOnboarding(institutionUserFiltersWithoutTenant, executionContext));

    verify(userService, never()).deleteByIdAndInstitutionIdAndProductId(any(), any());
  }

}
