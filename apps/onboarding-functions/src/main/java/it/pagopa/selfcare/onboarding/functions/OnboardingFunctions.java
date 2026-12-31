package it.pagopa.selfcare.onboarding.functions;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.applicationinsights.telemetry.SeverityLevel;
import com.microsoft.azure.functions.*;
import com.microsoft.azure.functions.annotation.AuthorizationLevel;
import com.microsoft.azure.functions.annotation.FunctionName;
import com.microsoft.azure.functions.annotation.HttpTrigger;
import com.microsoft.durabletask.*;
import com.microsoft.durabletask.azurefunctions.DurableActivityTrigger;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import com.microsoft.durabletask.azurefunctions.DurableClientInput;
import com.microsoft.durabletask.azurefunctions.DurableOrchestrationTrigger;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.config.AggregateBatchConfig;
import it.pagopa.selfcare.onboarding.config.RetryPolicyConfig;
import it.pagopa.selfcare.onboarding.context.HttpTenantContext;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.context.TenantDataIsolation;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionSendEmail;
import it.pagopa.selfcare.onboarding.dto.OnboardingAggregateOrchestratorInput;
import it.pagopa.selfcare.onboarding.dto.ManagingInstitutionGetEmailRequest;
import it.pagopa.selfcare.onboarding.dto.OnboardingOrchestrationInput;
import it.pagopa.selfcare.onboarding.dto.UserMail;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.OnboardingAttachment;
import it.pagopa.selfcare.onboarding.entity.OnboardingWorkflow;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.service.TelemetryService;
import it.pagopa.selfcare.onboarding.mapper.OnboardingMapper;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.ContractService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.FunctionInvocationLogger;
import it.pagopa.selfcare.onboarding.service.HttpAuthorization;
import it.pagopa.selfcare.onboarding.service.HttpFunctionGuard;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.UserService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.utils.InstitutionUtils;
import it.pagopa.selfcare.onboarding.utils.ProductConfigUtils;
import it.pagopa.selfcare.onboarding.dto.AttachmentTemplate;
import it.pagopa.selfcare.onboarding.workflow.*;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import jakarta.ws.rs.core.Response;
import org.apache.commons.lang3.StringUtils;
import org.openapi.quarkus.core_json.model.DelegationResponse;
import org.openapi.quarkus.document_json.api.DocumentContentControllerApi;
import org.openapi.quarkus.product_json.model.ManagingInstitution;
import org.openapi.quarkus.product_json.model.OnboardingType;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static it.pagopa.selfcare.onboarding.functions.CommonFunctions.FORMAT_LOGGER_ONBOARDING_STRING;
import static it.pagopa.selfcare.onboarding.functions.utils.ActivityName.*;
import static it.pagopa.selfcare.onboarding.utils.Utils.*;
import static jakarta.ws.rs.core.Response.Status.Family.SUCCESSFUL;

/** Azure Functions with HTTP Trigger integrated with Quarkus */
public class OnboardingFunctions {

  public static final String CREATED_NEW_ONBOARDING_ORCHESTRATION_WITH_INSTANCE_ID_MSG =
      "Created new Onboarding orchestration with instance ID = ";
  private static final String UNKNOWN = "unknown";
  private static final String CREATED_NEW_BUILD_ATTACHMENTS_ORCHESTRATION_WITH_INSTANCE_ID_MSG =
      "Created new Build Attachments orchestration with instance ID = ";
  public static final String PRODUCT_ID = "productId";
  public static final String ONBOARDING_ID = "onboardingId";
  public static final String MANAGING_INSTITUTION_ID = "managingInstitutionId";
  public static final String MANAGING_INSTITUTION_DESCRIPTION = "managingInstitutionDescription";
  public static final String USER_MAIL_UUID = "userMailUuid";

  private final OnboardingService onboardingService;
  private final CompletionService completionService;
  private final ContractService contractService;
  private final DocumentService documentService;
  private final UserService userService;
  private final TelemetryService telemetryService;
  private final HttpFunctionGuard httpFunctionGuard;
  private final ProductService productService;

  private final ObjectMapper objectMapper;
  private final TaskOptions optionsRetry;

  private final OnboardingMapper onboardingMapper;
  private final AggregateBatchConfig aggregateBatchConfig;
  private final TenantDataIsolation tenantDataIsolation;

  public OnboardingFunctions(
      OnboardingService onboardingService,
      ObjectMapper objectMapper,
      RetryPolicyConfig retryPolicyConfig,
      CompletionService completionService,
      ContractService contractService,
      OnboardingMapper onboardingMapper,
      ProductService productService,
      AggregateBatchConfig aggregateBatchConfig,
      DocumentService documentService,
      TelemetryService telemetryService,
      UserService userService,
      HttpFunctionGuard httpFunctionGuard,
      TenantDataIsolation tenantDataIsolation) {
    this.onboardingService = onboardingService;
    this.objectMapper = objectMapper;
    this.completionService = completionService;
    this.contractService = contractService;
    this.onboardingMapper = onboardingMapper;
    this.productService = productService;
    this.aggregateBatchConfig = aggregateBatchConfig;
    this.documentService = documentService;
    this.telemetryService = telemetryService;
    this.userService = userService;
    this.httpFunctionGuard = httpFunctionGuard;
    this.tenantDataIsolation = tenantDataIsolation;
    optionsRetry = new TaskOptions(retryHandler(retryPolicyConfig));
  }

  /**
   * Same attempts and backoff as the durabletask {@link RetryPolicy} (identical durable timers, so
   * in-flight instances replay unchanged), but stops immediately on definitive client errors.
   */
  static RetryHandler retryHandler(RetryPolicyConfig config) {
    final long firstRetryMillis = Duration.ofSeconds(config.firstRetryInterval()).toMillis();
    return retryContext -> {
      int attempt = retryContext.getLastAttemptNumber();
      if (attempt >= config.maxAttempts() || isNonRetryable(retryContext.getLastFailure())) {
        return false;
      }
      long delayMillis =
          Math.multiplyExact(firstRetryMillis, (long) Math.pow(config.backoffCoefficient(), attempt));
      if (delayMillis > 0) {
        retryContext.getOrchestrationContext().createTimer(Duration.ofMillis(delayMillis)).await();
      }
      return true;
    };
  }

  private static boolean isNonRetryable(FailureDetails failure) {
    String marker = NonRetryableRestClientException.class.getSimpleName();
    return failure != null
        && (StringUtils.contains(failure.getErrorType(), marker)
            || StringUtils.contains(failure.getErrorMessage(), marker)
            || StringUtils.contains(failure.getStackTrace(), marker));
  }

  /**
   * This HTTP-triggered function starts the orchestration. Depending on the time required to get
   * the response from the orchestration instance, there are two cases: * The orchestration
   * instances complete within the defined timeout and the response is the actual orchestration
   * instance output, delivered synchronously. * The orchestration instances can't complete within
   * the defined timeout, and the response is the default one described in http api uri
   */
  @FunctionName(START_ONBOARDING_ORCHESTRATION)
  public HttpResponseMessage startOrchestration(
      @HttpTrigger(
              name = "req",
              methods = {HttpMethod.GET, HttpMethod.POST},
              authLevel = AuthorizationLevel.FUNCTION)
          HttpRequestMessage<Optional<String>> request,
      @DurableClientInput(name = "durableContext") DurableClientContext durableContext,
      final ExecutionContext context) {

    HttpAuthorization authorization =
        httpFunctionGuard.authorize(START_ONBOARDING_ORCHESTRATION, request, context);
    if (authorization.isRejected()) {
      return authorization.rejection();
    }
    String userId = authorization.caller().userId();

    final String onboardingId = request.getQueryParameters().get(ONBOARDING_ID);
    final String timeoutString = request.getQueryParameters().get("timeout");

    final String tenantId;
    try {
      tenantId = TenantContext.resolve(HttpTenantContext.tenantHeader(request));
    } catch (IllegalArgumentException exception) {
      context.getLogger().warning("Rejected orchestration start with invalid tenant");
      return request.createResponseBuilder(HttpStatus.BAD_REQUEST).body("Invalid tenant context").build();
    }

    try (DurableTaskClient client = durableContext.getClient()) {
      String instanceId =
          client.scheduleNewOrchestrationInstance(
              "Onboardings",
              getOnboardingOrchestrationInputString(
                  objectMapper, new OnboardingOrchestrationInput(onboardingId, tenantId)));

      telemetryService.trackFunction(
          START_ONBOARDING_ORCHESTRATION,
          String.format(
              "%s %s", CREATED_NEW_ONBOARDING_ORCHESTRATION_WITH_INSTANCE_ID_MSG, instanceId),
          SeverityLevel.Information,
          Map.of(
              ONBOARDING_ID, onboardingId,
              FunctionInvocationLogger.USER_ID_PROPERTY, userId,
              "instanceId", instanceId));

      try {

        /* if timeout is null, caller wants response asynchronously */
        if (Objects.isNull(timeoutString)) {
          return durableContext.createCheckStatusResponse(request, instanceId);
        }

        int timeoutInSeconds = Integer.parseInt(timeoutString);
        OrchestrationMetadata metadata =
            client.waitForInstanceCompletion(instanceId, Duration.ofSeconds(timeoutInSeconds), true);

        boolean isFailed =
            Optional.ofNullable(metadata)
                .map(
                    orchestration ->
                        OrchestrationRuntimeStatus.FAILED.equals(orchestration.getRuntimeStatus()))
                .orElse(true);

        return isFailed
            ? request.createResponseBuilder(HttpStatus.INTERNAL_SERVER_ERROR).build()
            : request.createResponseBuilder(HttpStatus.OK).build();
      } catch (TimeoutException timeoutEx) {
        // timeout expired - return a 202 response
        return durableContext.createCheckStatusResponse(request, instanceId);
      }
    }
  }

  /**
   * Best-effort processing of a single aggregate: any failure is logged and rethrown to the batch
   * orchestrator, which records it without blocking the other aggregates. The aggregator onboarding
   * (input id) is never marked FAILED here: only the aggregate onboarding, once created.
   */
  @FunctionName(ONBOARDINGS_AGGREGATE_ORCHESTRATOR)
  public void onboardingsAggregateOrchestrator(
      @DurableOrchestrationTrigger(name = "taskOrchestrationContext") TaskOrchestrationContext ctx,
      ExecutionContext functionContext) {
    String onboardingAggregate = ctx.getInput(String.class);
    OnboardingAggregateOrchestratorInput aggregateInput =
        readOnboardingAggregateOrchestratorInputValue(objectMapper, onboardingAggregate);
    String aggregatorId = Objects.requireNonNullElse(aggregateInput.getId(), UNKNOWN);
    String aggregateTaxCode =
        Optional.ofNullable(aggregateInput.getAggregate()).map(Institution::getTaxCode).orElse(UNKNOWN);
    boolean existsDelegation;
    try (TenantContext.Scope ignored = TenantContext.open(aggregateInput.getTenantId())) {
      existsDelegation =
          Boolean.parseBoolean(
              ctx.callActivity(
                      EXISTS_DELEGATION_ACTIVITY, onboardingAggregate, optionsRetry, String.class)
                  .await());
    } catch (TaskFailedException | GenericOnboardingException e) {
      // Conservative choice: skip the aggregate rather than risk a duplicate delegation.
      log(
          ctx,
          functionContext,
          SeverityLevel.Error,
          String.format(
              "Error checking delegation for aggregate %s of aggregator %s, aggregate skipped: %s",
              aggregateTaxCode, aggregatorId, e.getMessage()),
          Map.of(ONBOARDING_ID, aggregatorId, "aggregateTaxCode", aggregateTaxCode));
      existsDelegation = true;
    }
    String onboardingId = null;
    try (TenantContext.Scope ignored = TenantContext.open(aggregateInput.getTenantId())) {
      if (!existsDelegation) {
        onboardingId =
            ctx.callActivity(
                    CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY,
                    onboardingAggregate,
                    optionsRetry,
                    String.class)
                .await();
        ctx.callSubOrchestrator(
                "Onboardings",
                getOnboardingOrchestrationInputString(
                    objectMapper, new OnboardingOrchestrationInput(onboardingId, aggregateInput.getTenantId())),
                String.class)
            .await();
      }
    } catch (TaskFailedException | ResourceNotFoundException ex) {
      if (onboardingId != null) {
        handleOrchestratorException(
            ctx, functionContext, aggregateInput.getTenantId(), onboardingId, ex);
      }
      throw ex;
    }
  }

  /**
   * This orchestrator manages the batch processing of aggregate onboardings.
   * It processes aggregates in controlled batches to avoid DB overload (TooManyRequests).
   * Uses do-while pattern for sequential batch processing with controlled parallelism.
   * Uses continueAsNew only to prevent history explosion after processing multiple batches.
   */
  @FunctionName(ONBOARDINGS_AGGREGATE_BATCH_ORCHESTRATOR)
  public void onboardingsAggregateBatchOrchestrator(
      @DurableOrchestrationTrigger(name = "taskOrchestrationContext") TaskOrchestrationContext ctx,
      ExecutionContext functionContext) {

    String input = ctx.getInput(String.class);
    var batchInput = readAggregatesBatchInput(objectMapper, input);

    List<String> allInputs = batchInput.getAggregateOrchestratorInputs();
    int currentIndex = batchInput.getCurrentIndex();
    int batchSize = aggregateBatchConfig.size();
    int batchesProcessed = 0;

    // Maximum number of batches to process before calling continueAsNew to reset orchestration history.
    // This prevents history explosion in long-running orchestrations.
    final int maxBatchesBeforeContinue = aggregateBatchConfig.maxBatchesBeforeContinue();

    // Delay in seconds between batch processing to avoid DB overload (TooManyRequests).
    final int delaySecondsBetweenBatches = aggregateBatchConfig.delaySeconds();

    do {
      int endIndex = Math.min(currentIndex + batchSize, allInputs.size());
      List<String> currentBatch = allInputs.subList(currentIndex, endIndex);

      final int logCurrentIndex = currentIndex;
      final int logEndIndex = endIndex;
      log(
          ctx,
          functionContext,
          SeverityLevel.Information,
          () ->
              String.format(
                  "Processing aggregate batch [%d-%d] of %d total for onboarding %s",
                  logCurrentIndex, logEndIndex - 1, allInputs.size(), batchInput.getOnboardingId()),
          Map.of(ONBOARDING_ID, batchInput.getOnboardingId()));

      // Process batch in parallel (controlled)
      List<Task<String>> batchTasks = new ArrayList<>();
      for (String aggregateInput : currentBatch) {
        batchTasks.add(ctx.callSubOrchestrator(ONBOARDINGS_AGGREGATE_ORCHESTRATOR, aggregateInput, String.class));
      }

      for (int i = 0; i < batchTasks.size(); i++) {
        try {
          batchTasks.get(i).await();
        } catch (TaskFailedException e) {
          batchInput.setFailedCount(batchInput.getFailedCount() + 1);
          String failedInput = currentBatch.get(i);
          log(
              ctx,
              functionContext,
              SeverityLevel.Error,
              String.format(
                  "Single aggregate orchestration failed during batch processing for onboarding %s, input [%s]: %s",
                  batchInput.getOnboardingId(), failedInput, e.getMessage()),
              Map.of(ONBOARDING_ID, batchInput.getOnboardingId()));
        }
      }

      currentIndex = endIndex;
      batchesProcessed++;

      // Delay between batches (skip on last batch)
      if (currentIndex < allInputs.size()) {
        ctx.createTimer(Duration.ofSeconds(delaySecondsBetweenBatches)).await();
      }

    } while (currentIndex < allInputs.size() && batchesProcessed < maxBatchesBeforeContinue);

    // continueAsNew only if there are more items and we hit the batch limit
    if (currentIndex < allInputs.size()) {
      batchInput.setCurrentIndex(currentIndex);
      String nextInput = getAggregatesBatchInputString(objectMapper, batchInput);
      ctx.continueAsNew(nextInput);
    } else {
      int failed = batchInput.getFailedCount();
      log(ctx, functionContext, failed == 0 ? SeverityLevel.Information : SeverityLevel.Warning, () -> String.format(
          "Completed all aggregate batches for onboarding %s: %d/%d aggregates failed (see previous errors)",
          batchInput.getOnboardingId(), failed, allInputs.size()), Map.of(ONBOARDING_ID, batchInput.getOnboardingId()));
    }
  }

  /**
   * This is the orchestrator function, which can schedule activity functions, create durable
   * timers, or wait for external events in a way that's completely fault-tolerant.
   */
  @FunctionName(ONBOARDINGS)
  public void onboardingsOrchestrator(
      @DurableOrchestrationTrigger(name = "taskOrchestrationContext") TaskOrchestrationContext ctx,
      ExecutionContext functionContext) {
    OnboardingOrchestrationInput orchestrationInput =
        readOnboardingOrchestrationInputValue(objectMapper, ctx.getInput(String.class));
    String onboardingId = orchestrationInput.getOnboardingId();
    Onboarding onboarding;
    WorkflowExecutor workflowExecutor;

    telemetryService.trackFunction(
        ONBOARDINGS,
        "OnboardingsOrchestrator trigger processed a request for onboardingId: " + onboardingId,
        SeverityLevel.Information,
        Map.of(ONBOARDING_ID, onboardingId));

    try (TenantContext.Scope ignored = TenantContext.open(orchestrationInput.getTenantId())) {
      String onboardingString = ctx.callActivity(GET_ONBOARDING_ACTIVITY, ctx.getInput(String.class), optionsRetry, String.class).await();
      if (onboardingString == null || onboardingString.isBlank()) {
        throw new ResourceNotFoundException(String.format("Onboarding with id %s not found!", onboardingId));
      }
      onboarding = readOnboardingValue(objectMapper, onboardingString);
      // without strict isolation, onboardings created before tenantId belong to the input tenant
      if (!tenantDataIsolation
          .ownerTenant(onboarding.getTenantId())
          .equals(TenantContext.requiredTenant())) {
        throw new IllegalArgumentException("Conflicting tenant context");
      }
      // Not a TaskFailedException: the status of an onboarding owned by the worker must not change here.
      if (WorkflowEngine.fromMarker(onboarding.getEngine()) != WorkflowEngine.DURABLE) {
        throw new IllegalArgumentException(
            String.format(
                "Onboarding %s is owned by engine %s: refused before any effect",
                onboardingId, onboarding.getEngine()));
      }

      switch (onboarding.getWorkflowType()) {
        case CONTRACT_REGISTRATION ->
            workflowExecutor = new WorkflowExecutorContractRegistration(objectMapper, optionsRetry, onboardingMapper);
        case CONTRACT_REGISTRATION_AGGREGATOR ->
            workflowExecutor =
                new WorkflowExecutorContractRegistrationAggregator(
                    objectMapper, optionsRetry, onboardingMapper);
        case CONTRACT_WITH_COUNTERSIGNATURE ->
            workflowExecutor = new WorkflowExecutorContractWithCountersignature(objectMapper, optionsRetry, onboardingMapper);
        case FOR_APPROVE ->
            workflowExecutor = new WorkflowExecutorForApprove(objectMapper, optionsRetry, onboardingMapper);
        case FOR_APPROVE_PT ->
            workflowExecutor = new WorkflowExecutorForApprovePt(objectMapper, optionsRetry);
        case FOR_APPROVE_GPU ->
            workflowExecutor = new WorkflowExecutorForApproveGpu(objectMapper, optionsRetry, onboardingMapper);
        case CONFIRMATION ->
            workflowExecutor = new WorkflowExecutorConfirmation(objectMapper, optionsRetry);
        case CONFIRMATION_AGGREGATE ->
            workflowExecutor = new WorkflowExecutorConfirmAggregate(objectMapper, optionsRetry);
        case CONFIRMATION_AGGREGATOR ->
            workflowExecutor = new WorkflowExecutorConfirmationAggregator(objectMapper, optionsRetry, onboardingMapper);
        case IMPORT -> workflowExecutor = new WorkflowExecutorImport(objectMapper, optionsRetry);
        case IMPORT_AGGREGATION -> workflowExecutor = new WorkflowExecutorImportAggregation(objectMapper, optionsRetry, onboardingMapper);
        case USERS -> workflowExecutor = new WorkflowExecutorForUsers(objectMapper, optionsRetry);
        case INCREMENT_REGISTRATION_AGGREGATOR ->
            workflowExecutor =
                new WorkflowExecutorIncrementRegistrationAggregator(
                    objectMapper, optionsRetry, onboardingMapper);
        case USERS_PG ->
            workflowExecutor = new WorkflowExecutorForUsersPg(objectMapper, optionsRetry);
        case USERS_EA ->
            workflowExecutor =
                new WorkflowExecutorForUsersEa(objectMapper, optionsRetry, onboardingMapper);
        case CONTRACT_UPDATE ->
            workflowExecutor = new WorkflowExecutorContractUpdate(objectMapper, optionsRetry);
        default -> {
          String errorMessage =
              String.format(
                  "Workflow options not found for onboardingId %s and workflowType %s",
                  onboardingId, onboarding.getWorkflowType());
          if (!ctx.getIsReplaying()) {
            functionContext.getLogger().severe(errorMessage);
          }
          throw new IllegalArgumentException(errorMessage);
        }
      }

      Optional<OnboardingStatus> optNextStatus;
      if (OnboardingStatus.TOBEVALIDATED.equals(onboarding.getStatus())
          && workflowExecutor.requiresManualApproval()
          && workflowExecutor.isMissingManualApproval(onboarding)) {
        if (!ctx.getIsReplaying()) {
          String phantomApprovalMessage =
              "Phantom approval detected for onboardingId: "
                  + onboardingId
                  + ". The orchestration was invoked without a recorded approver "
                  + "(processedByUserUid is missing): the transition was triggered without a manual approval. "
                  + "The onboarding stays in TOBEVALIDATED and is not advanced.";
          functionContext.getLogger().warning(phantomApprovalMessage);
          telemetryService.trackFunction(
              ONBOARDINGS,
              phantomApprovalMessage,
              SeverityLevel.Warning,
              Map.of(ONBOARDING_ID, onboardingId, PRODUCT_ID,
                  onboarding.getProductId() != null ? onboarding.getProductId() : UNKNOWN));
        }
        return;
      }

      OnboardingStatus startingStatus = onboarding.getStatus();
      optNextStatus = workflowExecutor.execute(ctx, onboarding);
      optNextStatus.ifPresent(
          onboardingStatus ->
              onboardingService.updateOnboardingStatus(
                  onboardingId, startingStatus, onboardingStatus));
    } catch (TaskFailedException | ResourceNotFoundException ex) {
      handleOrchestratorException(
          ctx, functionContext, orchestrationInput.getTenantId(), onboardingId, ex);
      throw ex;
    }
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(BUILD_CONTRACT_ACTIVITY_NAME)
  public void buildContract(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
      telemetryService.trackFunction(
        BUILD_CONTRACT_ACTIVITY_NAME,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            BUILD_CONTRACT_ACTIVITY_NAME,
            onboardingWorkflowString),
        SeverityLevel.Information,
        Map.of("onboardingWorkflow", onboardingWorkflowString));
    OnboardingWorkflow onboardingWorkflow = readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    runWithTenant(onboardingWorkflow, () -> onboardingService.createContract(onboardingWorkflow));
  }

  /** This HTTP-triggered function invokes an orchestration to build attachments and save tokens */
  @FunctionName(TRIGGER_BUILD_ATTACHMENTS_AND_SAVE_TOKENS)
  public HttpResponseMessage buildAttachmentsAndSaveTokens(
      @HttpTrigger(
              name = "req",
              methods = {HttpMethod.POST},
              authLevel = AuthorizationLevel.FUNCTION)
          HttpRequestMessage<Optional<String>> request,
      @DurableClientInput(name = "durableContext") DurableClientContext durableContext,
      final ExecutionContext context) {
    HttpAuthorization authorization =
        httpFunctionGuard.authorize(TRIGGER_BUILD_ATTACHMENTS_AND_SAVE_TOKENS, request, context);
    if (authorization.isRejected()) {
      return authorization.rejection();
    }
    String userId = authorization.caller().userId();
    Optional<String> onboardingString = request.getBody();

    if (onboardingString.isEmpty()) {
      return request
          .createResponseBuilder(HttpStatus.BAD_REQUEST)
          .body("Body can not be empty")
          .build();
    }

    try (DurableTaskClient client = durableContext.getClient()) {
      String instanceId =
          client.scheduleNewOrchestrationInstance(
              "BuildAttachmentAndSaveToken", onboardingString.get());
      telemetryService.trackFunction(
          TRIGGER_BUILD_ATTACHMENTS_AND_SAVE_TOKENS,
          String.format(
              "%s %s", CREATED_NEW_BUILD_ATTACHMENTS_ORCHESTRATION_WITH_INSTANCE_ID_MSG, instanceId),
          SeverityLevel.Information,
          Map.of(
              "instanceId", instanceId,
              FunctionInvocationLogger.USER_ID_PROPERTY, userId));

      return durableContext.createCheckStatusResponse(request, instanceId);
    }
  }

  /**
   * This function is the orchestrator that manages the build attachment process, it is responsible
   * for invoking the activity function "BuildAttachment" and "saveTokenAttachment" until there are
   * no more attachment to process.
   */
  @FunctionName(BUILD_ATTACHMENTS_SAVE_TOKENS_ACTIVITY)
  public void buildAttachmentAndSaveToken(
      @DurableOrchestrationTrigger(name = "taskOrchestrationContext") TaskOrchestrationContext ctx,
      ExecutionContext functionContext)
      throws JsonProcessingException {

    String onboardingString = ctx.getInput(String.class);
    Onboarding onboarding = objectMapper.readValue(onboardingString, Onboarding.class);
    try (TenantContext.Scope ignored = TenantContext.open(onboarding.getTenantId())) {
    // product lookup in a retried activity: outbound calls need an Auth service token
    AttachmentTemplate[] attachments =
        ctx.callActivity(
                GET_ATTACHMENT_TEMPLATES_ACTIVITY,
                onboardingString,
                optionsRetry,
                AttachmentTemplate[].class)
            .await();

    Arrays.stream(Objects.requireNonNullElse(attachments, new AttachmentTemplate[0]))
        .forEach(
            attachment -> {
              OnboardingAttachment onboardingAttachment =
                  OnboardingAttachment.builder()
                      .attachment(attachment)
                      .onboarding(onboarding)
                      .build();
              ctx.callActivity(
                      BUILD_ATTACHMENT_ACTIVITY_NAME,
                      onboardingAttachment,
                      optionsRetry,
                      String.class)
                  .await();
              ctx.callActivity(
                      SAVE_TOKEN_WITH_ATTACHMENT_ACTIVITY_NAME,
                      onboardingAttachment,
                      optionsRetry,
                      String.class)
                  .await();
            });
    log(
        ctx,
        functionContext,
        SeverityLevel.Information,
        "BuildAttachmentAndSaveToken orchestration completed",
        Map.of(ONBOARDING_ID, onboarding.getId(), PRODUCT_ID, onboarding.getProductId()));
    }
  }

  private void log(
      TaskOrchestrationContext ctx,
      ExecutionContext fCtx,
      SeverityLevel severityLevel,
      Supplier<String> messageSupplier,
      Map<String, String> properties) {
    if (!ctx.getIsReplaying()) {
      String message = messageSupplier.get();
      fCtx.getLogger().info(message);
      telemetryService.trackFunction(fCtx.getFunctionName(), message, severityLevel, properties);
    }
  }

  private void log(
      TaskOrchestrationContext ctx,
      ExecutionContext fCtx,
      SeverityLevel severityLevel,
      String message,
      Map<String, String> properties) {
    if (!ctx.getIsReplaying()) {
      fCtx.getLogger().info(message);
      telemetryService.trackFunction(fCtx.getFunctionName(), message, severityLevel, properties);
    }
  }

  private void runWithTenant(Onboarding onboarding, Runnable runnable) {
    try (TenantContext.Scope ignored = TenantContext.open(onboarding.getTenantId())) {
      runnable.run();
    }
  }

  private <T> T callWithTenant(Onboarding onboarding, Supplier<T> supplier) {
    try (TenantContext.Scope ignored = TenantContext.open(onboarding.getTenantId())) {
      return supplier.get();
    }
  }

  private void runWithTenant(OnboardingWorkflow onboardingWorkflow, Runnable runnable) {
    runWithTenant(onboardingWorkflow.getOnboarding(), runnable);
  }

  private <T> T callWithTenant(OnboardingWorkflow onboardingWorkflow, Supplier<T> supplier) {
    return callWithTenant(onboardingWorkflow.getOnboarding(), supplier);
  }

  private void runWithTenant(OnboardingAttachment onboardingAttachment, Runnable runnable) {
    runWithTenant(onboardingAttachment.getOnboarding(), runnable);
  }

  private <T> T callWithTenant(
      OnboardingAggregateOrchestratorInput onboarding, Supplier<T> supplier) {
    try (TenantContext.Scope ignored = TenantContext.open(onboarding.getTenantId())) {
      return supplier.get();
    }
  }

  private void handleOrchestratorException(
      TaskOrchestrationContext ctx,
      ExecutionContext fCtx,
      String tenantId,
      String onboardingId,
      Exception ex) {
    log(
        ctx,
        fCtx,
        SeverityLevel.Warning,
        "Error during workflow execution: " + ex.getMessage(),
        Map.of(ONBOARDING_ID, onboardingId));
    // The scope of the orchestrator is already closed when its catch block runs.
    try (TenantContext.Scope ignored = TenantContext.open(tenantId)) {
      onboardingService.updateOnboardingStatusAndInstanceId(
          onboardingId, OnboardingStatus.FAILED, ctx.getInstanceId());
    }
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(BUILD_ATTACHMENT_ACTIVITY_NAME)
  public void buildAttachment(
      @DurableActivityTrigger(name = "onboardingString") String onboardingAttachmentString,
      final ExecutionContext context) {
    OnboardingAttachment onboardingAttachment = readOnboardingAttachmentValue(objectMapper, onboardingAttachmentString);

    Map<String, String> properties =
        Map.of(
            ONBOARDING_ID, onboardingAttachment.getOnboarding().getId(),
            PRODUCT_ID, onboardingAttachment.getOnboarding().getProductId());
    telemetryService.trackFunction(
        BUILD_ATTACHMENT_ACTIVITY_NAME,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            BUILD_ATTACHMENT_ACTIVITY_NAME,
            onboardingAttachmentString),
        SeverityLevel.Information,
        properties);
    runWithTenant(onboardingAttachment, () -> onboardingService.createAttachment(onboardingAttachment));
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME)
  public void saveToken(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
    OnboardingWorkflow onboardingWorkflow =
        readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    Map<String, String> properties =
        Map.of(
            ONBOARDING_ID, onboardingWorkflow.getOnboarding().getId(),
            PRODUCT_ID, onboardingWorkflow.getOnboarding().getProductId());
    telemetryService.trackFunction(
        SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SAVE_TOKEN_WITH_CONTRACT_ACTIVITY_NAME,
            onboardingWorkflowString),
        SeverityLevel.Information,
        properties);
    runWithTenant(
        onboardingWorkflow, () -> onboardingService.saveTokenWithContract(onboardingWorkflow));
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(SAVE_TOKEN_WITH_ATTACHMENT_ACTIVITY_NAME)
  public void saveTokenAttachment(
      @DurableActivityTrigger(name = "onboardingString") String onboardingAttachmentString,
      final ExecutionContext context) {
    OnboardingAttachment onboardingAttachment = readOnboardingAttachmentValue(objectMapper, onboardingAttachmentString);
    Map<String, String> properties =
        Map.of(
            ONBOARDING_ID, onboardingAttachment.getOnboarding().getId(),
            PRODUCT_ID, onboardingAttachment.getOnboarding().getProductId());
    telemetryService.trackFunction(
        SAVE_TOKEN_WITH_ATTACHMENT_ACTIVITY_NAME,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SAVE_TOKEN_WITH_ATTACHMENT_ACTIVITY_NAME,
            onboardingAttachmentString),
        SeverityLevel.Information,
        properties);
    runWithTenant(
        onboardingAttachment, () -> onboardingService.saveTokenWithAttachment(onboardingAttachment));
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(SEND_MAIL_REGISTRATION_FOR_CONTRACT)
  public void sendMailRegistrationForContract(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
    OnboardingWorkflow onboardingWorkflow = readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_FOR_CONTRACT,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_REGISTRATION_FOR_CONTRACT,
            onboardingWorkflowString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboardingWorkflow.getOnboarding().getId(),
            PRODUCT_ID, onboardingWorkflow.getOnboarding().getProductId()));
    runWithTenant(
        onboardingWorkflow,
        () -> onboardingService.sendMailRegistrationForContract(onboardingWorkflow));
  }

  @FunctionName(SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY)
  public void sendMailRegistrationForContractWhenApprove(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
    OnboardingWorkflow onboardingWorkflow = readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_REGISTRATION_FOR_CONTRACT_WHEN_APPROVE_ACTIVITY,
            onboardingWorkflowString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboardingWorkflow.getOnboarding().getId(),
            PRODUCT_ID, onboardingWorkflow.getOnboarding().getProductId()));
    runWithTenant(
        onboardingWorkflow,
        () -> onboardingService.sendMailRegistrationForContractWhenApprove(onboardingWorkflow));
  }

  @FunctionName(SEND_MAIL_REGISTRATION_REQUEST_ACTIVITY)
  public void sendMailRegistration(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_REQUEST_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_REGISTRATION_REQUEST_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.sendMailRegistration(onboarding));
  }

  /** This is the activity function that gets invoked by the orchestrator function. */
  @FunctionName(SEND_MAIL_REGISTRATION_FOR_USER)
  public void sendMailRegistrationForUser(
          @DurableActivityTrigger(name = "onboardingString") String onboardingString,
          final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_FOR_USER,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, SEND_MAIL_REGISTRATION_FOR_USER, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.sendMailRegistrationForUser(onboarding));
  }

  @FunctionName(SEND_MAIL_NOTIFICATION_MANAGING_INSTITUTION)
  public void sendMailNotificationManagerInstitution(
          @DurableActivityTrigger(name = "managingInstitutionSendEmail") ManagingInstitutionSendEmail managingInstitutionSendEmail,
          final ExecutionContext context) {
    telemetryService.trackFunction(
            SEND_MAIL_NOTIFICATION_MANAGING_INSTITUTION,
            String.format(
                    FORMAT_LOGGER_ONBOARDING_STRING,
                    SEND_MAIL_NOTIFICATION_MANAGING_INSTITUTION,
                    managingInstitutionSendEmail),
            SeverityLevel.Information,
            Map.of(
                    PRODUCT_ID, managingInstitutionSendEmail.getProductId(),
                    MANAGING_INSTITUTION_ID, managingInstitutionSendEmail.getManagingInstitutionId(),
                    MANAGING_INSTITUTION_DESCRIPTION, managingInstitutionSendEmail.getOnboardingInstitutionDescription(),
                    USER_MAIL_UUID, managingInstitutionSendEmail.getUserMailUuid()));
    try (TenantContext.Scope ignored = TenantContext.open(managingInstitutionSendEmail.getTenantId())) {
      onboardingService.sendMailManagingInstitution(managingInstitutionSendEmail);
    }
  }

  @FunctionName(SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER)
  public void sendMailRegistrationForUserRequester(
          @DurableActivityTrigger(name = "onboardingString") String onboardingString,
          final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_REGISTRATION_FOR_USER_REQUESTER,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.sendMailRegistrationForUserRequester(onboarding));
  }


  @FunctionName(SEND_MAIL_REGISTRATION_APPROVE_ACTIVITY)
  public void sendMailRegistrationApprove(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_REGISTRATION_APPROVE_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_REGISTRATION_APPROVE_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.sendMailRegistrationApprove(onboarding));
  }

  @FunctionName(SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY)
  public void sendMailOnboardingApprove(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_ONBOARDING_APPROVE_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.sendMailOnboardingApprove(onboarding));
  }

  @FunctionName(CREATE_INSTITUTION_ACTIVITY)
  public String createInstitutionAndPersistInstitutionId(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        CREATE_INSTITUTION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, CREATE_INSTITUTION_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.createInstitutionAndPersistInstitutionId(onboarding));
  }

  @FunctionName(RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY)
  public String resolveAggregatorInstitutionId(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, RESOLVE_AGGREGATOR_INSTITUTION_ID_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.resolveAggregatorInstitutionId(onboarding));
  }

  @FunctionName(STORE_ONBOARDING_ACTIVATEDAT)
  public void storeOnboardingActivatedAt(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        STORE_ONBOARDING_ACTIVATEDAT,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, STORE_ONBOARDING_ACTIVATEDAT, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.persistActivatedAt(onboarding));
  }

  @FunctionName(REJECT_OUTDATED_ONBOARDINGS)
  public void rejectOutdatedOnboardings(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
      Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        REJECT_OUTDATED_ONBOARDINGS,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, REJECT_OUTDATED_ONBOARDINGS, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.rejectOutdatedOnboardings(onboarding));
  }

  @FunctionName(OVERRIDE_PENDING_ONBOARDINGS)
  public void overridePendingOnboardings(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
      Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        OVERRIDE_PENDING_ONBOARDINGS,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, OVERRIDE_PENDING_ONBOARDINGS, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.overridePendingOnboardings(onboarding));
  }

  @FunctionName(SYNC_PRODUCT_USERS_ACTIVITY)
  public void syncProductUsers(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SYNC_PRODUCT_USERS_ACTIVITY,
        String.format(FORMAT_LOGGER_ONBOARDING_STRING, SYNC_PRODUCT_USERS_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.syncProductUsers(onboarding));
  }

  @FunctionName(ACTIVATE_CONTRACT_ACTIVITY)
  public void activateContract(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        ACTIVATE_CONTRACT_ACTIVITY,
        String.format(FORMAT_LOGGER_ONBOARDING_STRING, ACTIVATE_CONTRACT_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.activateContract(onboarding));
  }

  @FunctionName(CLEAR_CONTRACT_UPDATE_REQUIRED_ACTIVITY)
  public void clearContractUpdateRequired(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        CLEAR_CONTRACT_UPDATE_REQUIRED_ACTIVITY,
        String.format(FORMAT_LOGGER_ONBOARDING_STRING, CLEAR_CONTRACT_UPDATE_REQUIRED_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.clearContractUpdateRequired(onboarding));
  }

  @FunctionName(CREATE_ONBOARDING_ACTIVITY)
  public void createOnboarding(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
      Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        CREATE_ONBOARDING_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, CREATE_ONBOARDING_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.persistOnboarding(onboarding));
  }

  @FunctionName(SEND_MAIL_COMPLETION_ACTIVITY)
  public void sendMailCompletion(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
    OnboardingWorkflow onboardingWorkflow = readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    telemetryService.trackFunction(
        SEND_MAIL_COMPLETION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            SEND_MAIL_COMPLETION_ACTIVITY,
            onboardingWorkflowString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboardingWorkflow.getOnboarding().getId(),
            PRODUCT_ID, onboardingWorkflow.getOnboarding().getProductId()));
    runWithTenant(onboardingWorkflow, () -> completionService.sendCompletedEmail(onboardingWorkflow));
  }

  @FunctionName(SEND_MAIL_REJECTION_ACTIVITY)
  public void sendMailRejection(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        SEND_MAIL_REJECTION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, SEND_MAIL_REJECTION_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.sendMailRejection(onboarding));
  }

  @FunctionName(CREATE_USERS_ACTIVITY)
  public void createOnboardedUsers(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        CREATE_USERS_ACTIVITY,
        String.format(FORMAT_LOGGER_ONBOARDING_STRING, CREATE_USERS_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> completionService.persistUsers(onboarding));
  }

  @FunctionName(CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY)
  public String createAggregateOnboardingRequest(
      @DurableActivityTrigger(name = "onboardingString")
          String onboardingAggregateOrchestratorInputString,
      final ExecutionContext context) {
    OnboardingAggregateOrchestratorInput onboarding =
        readOnboardingAggregateOrchestratorInputValue(
            objectMapper, onboardingAggregateOrchestratorInputString);
    telemetryService.trackFunction(
        CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            CREATE_AGGREGATE_ONBOARDING_REQUEST_ACTIVITY,
            onboardingAggregateOrchestratorInputString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.createAggregateOnboardingRequest(onboarding));
  }

  @FunctionName(CREATE_DELEGATION_ACTIVITY)
  public String createDelegationForAggregation(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        CREATE_DELEGATION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, CREATE_DELEGATION_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.createDelegation(onboarding));
  }

  @FunctionName(EXISTS_DELEGATION_ACTIVITY)
  public String existsDelegation(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    OnboardingAggregateOrchestratorInput onboarding =
        readOnboardingAggregateOrchestratorInputValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        EXISTS_DELEGATION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, EXISTS_DELEGATION_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.existsDelegation(onboarding));
  }

  @FunctionName(VERIFY_ONBOARDING_AGGREGATE_ACTIVITY)
  public String verifyOnboardingAggregate(
          @DurableActivityTrigger(name = "onboardingString") String onboardingString,
          final ExecutionContext context) {
    OnboardingAggregateOrchestratorInput onboarding =
        readOnboardingAggregateOrchestratorInputValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        VERIFY_ONBOARDING_AGGREGATE_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            VERIFY_ONBOARDING_AGGREGATE_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(onboarding, () -> completionService.verifyOnboardingAggregate(onboarding));
  }

  /**
   * This HTTP-triggered function retrieves onboarding given its identifier After that, It sends a
   * message on topics through the event bus
   */
  @FunctionName("TestSendEmail")
  public HttpResponseMessage sendTestEmail(
      @HttpTrigger(
              name = "req",
              methods = {HttpMethod.POST},
              authLevel = AuthorizationLevel.FUNCTION)
          HttpRequestMessage<Optional<String>> request,
      final ExecutionContext context) {
    HttpAuthorization authorization =
        httpFunctionGuard.authorize("TestSendEmail", request, context);
    if (authorization.isRejected()) {
      return authorization.rejection();
    }
    TenantContext.Scope tenantScope;
    try {
      tenantScope = HttpTenantContext.open(request, context);
    } catch (IllegalArgumentException exception) {
      return request
          .createResponseBuilder(HttpStatus.BAD_REQUEST)
          .body("Invalid tenant context")
          .build();
    }
    try (TenantContext.Scope ignored = tenantScope) {
      completionService.sendTestEmail();
    }
    return request.createResponseBuilder(HttpStatus.OK).build();
  }

  @FunctionName(CREATE_AGGREGATES_CSV_ACTIVITY)
  public void createAggregatesCsv(
      @DurableActivityTrigger(name = "onboardingString") String onboardingWorkflowString,
      final ExecutionContext context) {
    OnboardingWorkflow onboardingWorkflow =
        readOnboardingWorkflowValue(objectMapper, onboardingWorkflowString);
    telemetryService.trackFunction(
        CREATE_AGGREGATES_CSV_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            CREATE_AGGREGATES_CSV_ACTIVITY,
            onboardingWorkflowString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboardingWorkflow.getOnboarding().getId(),
            PRODUCT_ID, onboardingWorkflow.getOnboarding().getProductId()));
    runWithTenant(
        onboardingWorkflow,
        () -> {
          DocumentContentControllerApi.UploadAggregatesCsvMultipartForm request =
              contractService.requestUploadAggregatesCsv(onboardingWorkflow);
          String onboardingId = onboardingWorkflow.getOnboarding().getId();
          try (Response response = documentService.uploadAggregatesCsv(request)) {
            ensureSuccessfulDocumentResponse(response, "upload aggregates csv", onboardingId);
          }
        });
  }

  @FunctionName(RETRIEVE_AGGREGATES_ACTIVITY)
  public String retrieveAggregates(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        RETRIEVE_AGGREGATES_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING, RETRIEVE_AGGREGATES_ACTIVITY, onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    List<DelegationResponse> delegationResponseList =
        callWithTenant(onboarding, () -> completionService.retrieveAggregates(onboarding));
    return getDelegationResponseListString(objectMapper, delegationResponseList);
  }

  @FunctionName(UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY)
  public void updateOnboardingExpiringDate(
          @DurableActivityTrigger(name = "onboardingString") String onboardingString,
          final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            UPDATE_ONBOARDING_EXPIRING_DATE_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    runWithTenant(onboarding, () -> onboardingService.updateOnboardingExpiringDate(onboarding));
  }

  @FunctionName(GET_ATTACHMENT_TEMPLATES_ACTIVITY)
  public AttachmentTemplate[] getAttachmentTemplates(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    return callWithTenant(
        onboarding,
        () ->
            ProductConfigUtils.attachments(
                    productService.getValidProduct(onboarding.getProductId()),
                    OnboardingType.INSTITUTION,
                    InstitutionUtils.getCurrentInstitutionType(onboarding))
                .stream()
                .filter(
                    attachment ->
                        attachment.getWorkflowType().contains(onboarding.getWorkflowType())
                            && onboarding.getStatus().equals(attachment.getWorkflowState()))
                .toArray(AttachmentTemplate[]::new));
  }

  @FunctionName(GET_SIGNING_CONFIGURATION_ACTIVITY)
  public SigningConfiguration getSigningConfiguration(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
        GET_SIGNING_CONFIGURATION_ACTIVITY,
        String.format(
            FORMAT_LOGGER_ONBOARDING_STRING,
            GET_SIGNING_CONFIGURATION_ACTIVITY,
            onboardingString),
        SeverityLevel.Information,
        Map.of(
            ONBOARDING_ID, onboarding.getId(),
            PRODUCT_ID, onboarding.getProductId()));
    return callWithTenant(
        onboarding,
        () -> productService.getValidProduct(onboarding.getProductId()).getSigningConfiguration());
  }

  @FunctionName(GET_MANAGING_INSTITUTION_ACTIVITY)
  public List<ManagingInstitution> getManagingInstitutions(
      @DurableActivityTrigger(name = "onboardingString") String onboardingString,
      final ExecutionContext context) {
    Onboarding onboarding = readOnboardingValue(objectMapper, onboardingString);
    telemetryService.trackFunction(
            GET_MANAGING_INSTITUTION_ACTIVITY,
            String.format(
                    FORMAT_LOGGER_ONBOARDING_STRING,
                    GET_MANAGING_INSTITUTION_ACTIVITY,
                    onboardingString),
            SeverityLevel.Information,
            Map.of(
                    ONBOARDING_ID, onboarding.getId(),
                    PRODUCT_ID, onboarding.getProductId()));
      List<ManagingInstitution> managingInstitutions =
          callWithTenant(
              onboarding,
              () -> productService.getValidProduct(onboarding.getProductId()).getManagingInstitutions());
      context.getLogger().info(() -> String.format("Found %d managing institution(s) for product %s", managingInstitutions.size(), onboarding.getProductId()));
      return managingInstitutions;
  }

  @FunctionName(GET_USER_EMAIL_UUID_ACTIVITY)
  public String getUserEmailUuid(
      @DurableActivityTrigger(name = "managingInstitutionGetEmailRequest") ManagingInstitutionGetEmailRequest request,
      final ExecutionContext context) {
    telemetryService.trackFunction(
            GET_MANAGING_INSTITUTION_ACTIVITY,
            String.format(
                    FORMAT_LOGGER_ONBOARDING_STRING,
                    GET_MANAGING_INSTITUTION_ACTIVITY,
                    request),
            SeverityLevel.Information,
            Map.of(
                    ONBOARDING_ID, request.getOnboardingId(),
                    PRODUCT_ID, request.getProductId(),
                    MANAGING_INSTITUTION_ID, request.getManagingInstitutionId()));
    List<UserMail> emails;
    try (TenantContext.Scope ignored = TenantContext.open(request.getTenantId())) {
      emails = userService.findEmailByInstitutionAndProducts(
          request.getManagingInstitutionId(),
          List.of(request.getProductId()));
    }

    return getEmailListString(objectMapper, emails);
  }

  @FunctionName(GET_ONBOARDING_ACTIVITY)
  public String getOnboardingActivity(
    @DurableActivityTrigger(name = "orchestrationInputString") String orchestrationInputString, final ExecutionContext context) {
    OnboardingOrchestrationInput input = readOnboardingOrchestrationInputValue(objectMapper, orchestrationInputString);
    telemetryService.trackFunction(
        GET_ONBOARDING_ACTIVITY,
        String.format(FORMAT_LOGGER_ONBOARDING_STRING, GET_ONBOARDING_ACTIVITY, orchestrationInputString),
        SeverityLevel.Information,
        Map.of(ONBOARDING_ID, input.getOnboardingId()));
    try (TenantContext.Scope ignored = TenantContext.open(input.getTenantId())) {
      return onboardingService.getOnboarding(input.getOnboardingId())
        .map(o -> getOnboardingString(objectMapper, o))
        .orElse("");
    }
  }

  private void ensureSuccessfulDocumentResponse(
      Response response, String operation, String onboardingId) {
    int status = response != null ? response.getStatus() : -1;
    if (response == null
        || response.getStatusInfo() == null
        || !SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
      throw new GenericOnboardingException(
          String.format(
              "Document service call failed while trying to %s for onboarding %s. status=%s",
              operation, onboardingId, status));
    }
  }
}
