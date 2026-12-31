package it.pagopa.selfcare.onboarding.functions;

import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.*;
import static it.pagopa.selfcare.onboarding.utils.Utils.getOnboardingOrchestrationInputString;
import static it.pagopa.selfcare.onboarding.utils.Utils.readOnboardingOrchestrationInputValue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.azure.functions.*;
import com.microsoft.azure.functions.annotation.*;
import com.microsoft.durabletask.DurableTaskClient;
import com.microsoft.durabletask.RetryPolicy;
import com.microsoft.durabletask.TaskOptions;
import com.microsoft.durabletask.TaskOrchestrationContext;
import com.microsoft.durabletask.azurefunctions.DurableActivityTrigger;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import com.microsoft.durabletask.azurefunctions.DurableClientInput;
import com.microsoft.durabletask.azurefunctions.DurableOrchestrationTrigger;
import it.pagopa.selfcare.onboarding.config.RetryPolicyConfig;
import it.pagopa.selfcare.onboarding.context.HttpTenantContext;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.context.TenantDataIsolation;
import it.pagopa.selfcare.onboarding.dto.EntityFilter;
import it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput;
import it.pagopa.selfcare.onboarding.dto.UserInstitutionFilters;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.*;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InstitutionFunctions {
  private static final Logger logger = LoggerFactory.getLogger(InstitutionFunctions.class.getName());
  private static final String FORMAT_LOGGER_INSTITUTION_STRING = "%s: %s";
  private final InstitutionService institutionService;
  private final UserService userService;
  private final OnboardingService onboardingService;
  private final ObjectMapper objectMapper;
  private final FunctionInvocationLogger functionInvocationLogger;
  private final HttpFunctionGuard httpFunctionGuard;
  private final TenantDataIsolation tenantDataIsolation;
  private final TaskOptions optionsRetry;

  public InstitutionFunctions(ObjectMapper objectMapper,
                              UserService userService,
                              InstitutionService institutionService,
                              OnboardingService onboardingService,
                              RetryPolicyConfig retryPolicyConfig,
                              FunctionInvocationLogger functionInvocationLogger,
                              HttpFunctionGuard httpFunctionGuard,
                              TenantDataIsolation tenantDataIsolation) {
    this.objectMapper = objectMapper;
    this.institutionService = institutionService;
    this.userService = userService;
    this.onboardingService = onboardingService;
    this.functionInvocationLogger = functionInvocationLogger;
    this.httpFunctionGuard = httpFunctionGuard;
    this.tenantDataIsolation = tenantDataIsolation;
    final int maxAttempts = retryPolicyConfig.maxAttempts();
    final Duration firstRetryInterval = Duration.ofSeconds(retryPolicyConfig.firstRetryInterval());
    RetryPolicy retryPolicy = new RetryPolicy(maxAttempts, firstRetryInterval);
    retryPolicy.setBackoffCoefficient(retryPolicyConfig.backoffCoefficient());
    this.optionsRetry = new TaskOptions(retryPolicy);
  }

  /**
   * This HTTP-triggered function invokes an orchestration to set the status of institution and user to DELETED
   */
  @FunctionName("TriggerDeleteInstitutionAndUser")
  public HttpResponseMessage deleteInstitutionAndUserTrigger(
    @HttpTrigger(name = "req", methods = {HttpMethod.GET}, authLevel = AuthorizationLevel.FUNCTION) HttpRequestMessage<Optional<String>> request,
    @DurableClientInput(name = "durableContext") DurableClientContext durableContext,

    final ExecutionContext context) {
    HttpAuthorization authorization =
        httpFunctionGuard.authorize("TriggerDeleteInstitutionAndUser", request, context);
    if (authorization.isRejected()) {
      return authorization.rejection();
    }
    String userId = authorization.caller().userId();

    final String onboardingId = request.getQueryParameters().get("onboardingId");
    if (Objects.isNull(onboardingId) || StringUtils.isBlank(onboardingId)) {
      return request
        .createResponseBuilder(HttpStatus.BAD_REQUEST)
        .body("onboardingId can't be null or empty")
        .build();
    }

    final String tenantId;
    try {
      tenantId = TenantContext.resolve(HttpTenantContext.tenantHeader(request));
    } catch (IllegalArgumentException exception) {
      context.getLogger().warning("Rejected delete orchestration start with invalid tenant");
      return request.createResponseBuilder(HttpStatus.BAD_REQUEST).body("Invalid tenant context").build();
    }

    try (DurableTaskClient client = durableContext.getClient()) {
      String instanceId =
          client.scheduleNewOrchestrationInstance(
              "DeleteInstitutionAndUserOnboarding",
              getOnboardingOrchestrationInputString(
                  objectMapper, new OnboardingOrchestrationInput(onboardingId, tenantId)));
      functionInvocationLogger.logOrchestrationStarted(
        "TriggerDeleteInstitutionAndUser", userId, instanceId);

      return durableContext.createCheckStatusResponse(request, instanceId);
    }
  }

  /**
   * This function is the orchestrator that manages the deletion of user and institution
   */
  @FunctionName("DeleteInstitutionAndUserOnboarding")
  public void deleteInstitutionAndUserOnboarding(
    @DurableOrchestrationTrigger(name = "taskOrchestrationContext") TaskOrchestrationContext ctx,
    ExecutionContext functionContext) throws JsonProcessingException {

    OnboardingOrchestrationInput input =
        readOnboardingOrchestrationInputValue(objectMapper, ctx.getInput(String.class));
    String onboardingId = input.getOnboardingId();
    if (functionContext.getLogger().isLoggable(Level.INFO)) {
      functionContext.getLogger().info("DeleteInstitutionAndUser orchestration started with input: " + onboardingId);
    }

    Onboarding onboarding;
    try (TenantContext.Scope ignored = TenantContext.open(input.getTenantId())) {
      onboarding = getOnboarding(onboardingId);
      // without strict isolation, onboardings created before tenantId belong to the input tenant
      String ownerTenant = tenantDataIsolation.ownerTenant(onboarding.getTenantId());
      if (!ownerTenant.equals(TenantContext.requiredTenant())) {
        throw new IllegalArgumentException("Conflicting tenant context");
      }
      onboarding.setTenantId(ownerTenant);
    }
    UserInstitutionFilters filters = getUserInstitutionFilters(onboarding);
    String filtersString = objectMapper.writeValueAsString(filters);

    processDocumentsDeletions(ctx, onboarding);
    processContractUpdatesDeletions(ctx, onboarding);
    processOnboardingDeletions(ctx, filtersString);
    processUserDeletions(ctx, filters);
    processSendEmailDeletions(ctx, onboarding);
    functionContext.getLogger().info("DeleteInstitutionAndUser orchestration completed");
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(DELETE_INSTITUTION_ONBOARDING_ACTIVITY_NAME)
  public void deleteInstitutionOnboarding(
    @DurableActivityTrigger(name = "filtersString") String filtersString,
    final ExecutionContext context) throws JsonProcessingException {
    context
      .getLogger()
      .info(
        () ->
          String.format(
            FORMAT_LOGGER_INSTITUTION_STRING,
            DELETE_INSTITUTION_ONBOARDING_ACTIVITY_NAME,
            filtersString));
    UserInstitutionFilters filters = objectMapper.readValue(filtersString, UserInstitutionFilters.class);
    try (TenantContext.Scope ignored = TenantContext.open(filters.getTenantId())) {
      institutionService.deleteByIdAndProductId(filters.getInstitutionId(), filters.getProductId());
    }
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(DELETE_USER_ONBOARDING_ACTIVITY_NAME)
  public void deleteUserOnboarding(
    @DurableActivityTrigger(name = "filtersString") String filtersString,
    final ExecutionContext context) throws JsonProcessingException {
    context
      .getLogger()
      .info(
        () ->
          String.format(
            FORMAT_LOGGER_INSTITUTION_STRING,
            DELETE_USER_ONBOARDING_ACTIVITY_NAME,
            filtersString));
    UserInstitutionFilters filters = objectMapper.readValue(filtersString, UserInstitutionFilters.class);
    try (TenantContext.Scope ignored = TenantContext.open(filters.getTenantId())) {
      userService.deleteByIdAndInstitutionIdAndProductId(filters.getInstitutionId(), filters.getProductId());
    }
  }

  private void processOnboardingDeletions(TaskOrchestrationContext ctx, String filters) {
    ctx.callActivity(
        DELETE_INSTITUTION_ONBOARDING_ACTIVITY_NAME,
        filters,
        optionsRetry,
        String.class)
      .await();
  }

  private void processUserDeletions(TaskOrchestrationContext ctx, UserInstitutionFilters filters) throws JsonProcessingException {

    logger.info("processUserDeletions started with filters: {}", filters);
    var filtersString = objectMapper.writeValueAsString(filters);

    ctx.callActivity(
          DELETE_USER_ONBOARDING_ACTIVITY_NAME,
          filtersString,
          optionsRetry,
          String.class)
         .await();

    logger.debug("processUserDeletions completed");
  }

  private void processDocumentsDeletions(TaskOrchestrationContext ctx, Onboarding onboarding) throws JsonProcessingException {
    logger.info("processDocumentsDeletions started with id: {}", onboarding.getId());
    EntityFilter entityFilter =
        EntityFilter.builder().value(onboarding.getId()).tenantId(onboarding.getTenantId()).build();
    String enrichedFilters = objectMapper.writeValueAsString(entityFilter);

    ctx.callActivity(
        DELETE_TOKEN_CONTRACT_ACTIVITY_NAME,
        enrichedFilters,
        optionsRetry,
        String.class)
      .await();

    ctx.callActivity(
        DELETE_USER_ATTACHMENTS_ACTIVITY_NAME,
        enrichedFilters,
        optionsRetry,
        String.class)
      .await();

    logger.debug("processDocumentsDeletions completed");
  }

  private void processContractUpdatesDeletions(TaskOrchestrationContext ctx, Onboarding onboarding) throws JsonProcessingException {
    String adhesionFilter = objectMapper.writeValueAsString(
        EntityFilter.builder().value(onboarding.getId()).tenantId(onboarding.getTenantId()).build());

    String contractUpdateIds = ctx.callActivity(
        GET_CONTRACT_UPDATE_ONBOARDING_IDS_ACTIVITY, adhesionFilter, optionsRetry, String.class).await();
    for (String contractUpdateId : objectMapper.readValue(contractUpdateIds, String[].class)) {
      String contractUpdateFilter = objectMapper.writeValueAsString(
          EntityFilter.builder().value(contractUpdateId).tenantId(onboarding.getTenantId()).build());
      ctx.callActivity(DELETE_TOKEN_CONTRACT_ACTIVITY_NAME, contractUpdateFilter, optionsRetry, String.class).await();
    }

    ctx.callActivity(REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY, adhesionFilter, optionsRetry, String.class).await();
  }

  @FunctionName(GET_CONTRACT_UPDATE_ONBOARDING_IDS_ACTIVITY)
  public String getContractUpdateOnboardingIds(
    @DurableActivityTrigger(name = "filtersString") String filtersString,
    final ExecutionContext context) throws JsonProcessingException {
    context.getLogger().info(() ->
        String.format(FORMAT_LOGGER_INSTITUTION_STRING, GET_CONTRACT_UPDATE_ONBOARDING_IDS_ACTIVITY, filtersString));
    EntityFilter entityFilter = objectMapper.readValue(filtersString, EntityFilter.class);
    try (TenantContext.Scope ignored = TenantContext.open(entityFilter.getTenantId())) {
      return objectMapper.writeValueAsString(onboardingService.findContractUpdateIdsWithContract(entityFilter.getValue()));
    }
  }

  @FunctionName(REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY)
  public void rejectPendingContractUpdates(
    @DurableActivityTrigger(name = "filtersString") String filtersString,
    final ExecutionContext context) throws JsonProcessingException {
    context.getLogger().info(() ->
        String.format(FORMAT_LOGGER_INSTITUTION_STRING, REJECT_PENDING_CONTRACT_UPDATES_ACTIVITY, filtersString));
    EntityFilter entityFilter = objectMapper.readValue(filtersString, EntityFilter.class);
    try (TenantContext.Scope ignored = TenantContext.open(entityFilter.getTenantId())) {
      onboardingService.rejectPendingContractUpdates(entityFilter.getValue());
    }
  }

  private void processSendEmailDeletions(TaskOrchestrationContext ctx, Onboarding onboarding)
      throws JsonProcessingException {
    logger.info("processSendEmailDeletions started with id: {}", onboarding.getId());
    String entityFilter = objectMapper.writeValueAsString(
        EntityFilter.builder().value(onboarding.getId()).tenantId(onboarding.getTenantId()).build());

    ctx.callActivity(
                    SEND_MAIL_DELETE_ACTIVITY,
                    entityFilter,
                    optionsRetry,
                    String.class)
            .await();

    logger.debug("processSendEmailDeletions completed");
  }

  private static UserInstitutionFilters getUserInstitutionFilters(Onboarding onboarding) {
    return UserInstitutionFilters
      .builder()
      .institutionId(onboarding.getInstitution().getId())
      .productId(onboarding.getProductId())
      .tenantId(onboarding.getTenantId())
      .build();
  }

  private Onboarding getOnboarding(String onboardingId) {
    return onboardingService
      .getOnboarding(onboardingId)
      .orElseThrow(
        () ->
          new ResourceNotFoundException(
            String.format("Onboarding with id %s not found!", onboardingId)));
  }

}
