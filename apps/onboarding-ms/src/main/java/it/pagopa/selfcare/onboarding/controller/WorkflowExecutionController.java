package it.pagopa.selfcare.onboarding.controller;

import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.controller.request.IncidentDecisionRequest;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionsResponse;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService.OperatorDecision;
import it.pagopa.selfcare.onboarding.service.helper.OperatorIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/** Reading and recovery have separate roles. Only a person can decide on an incident. */
@Authenticated
@Path("/v1/workflow-executions")
@Tag(name = "Workflow Execution Controller")
@RequiredArgsConstructor
public class WorkflowExecutionController {

  private final WorkflowExecutionService workflowExecutionService;
  private final OperatorIdentity operatorIdentity;

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @RolesAllowed("${onboarding-ms.workflow.reader-role}")
  @Operation(
      summary = "Get the workflow executions of the worker",
      description =
          "Returns the executions of an onboarding, or all those of the tenant with an open "
              + "incident when the onboarding is not given. The oldest come first.",
      operationId = "getWorkflowExecutions")
  public Uni<WorkflowExecutionsResponse> getWorkflowExecutions(
      @QueryParam("onboardingId") String onboardingId,
      @QueryParam("page") @DefaultValue("0") @Min(0) int page,
      @QueryParam("size") @DefaultValue("20") @Min(1) @Max(100) int size) {
    return workflowExecutionService.findExecutions(onboardingId, page, size);
  }

  @POST
  @Path("/{onboardingId}/{commandId}/resume")
  @Consumes(MediaType.APPLICATION_JSON)
  @RolesAllowed("${onboarding-ms.workflow.operator-role}")
  @Operation(
      summary = "Resume a workflow execution stopped by an incident",
      description =
          "The execution starts again from the step that failed: completed steps are not repeated. "
              + "An email with an unknown outcome is sent again.",
      operationId = "resumeWorkflowExecution")
  @APIResponse(responseCode = "204", description = "Decision applied")
  @APIResponse(responseCode = "400", description = "The reason is missing or too long")
  @APIResponse(responseCode = "404", description = "The onboarding has no such command")
  @APIResponse(
      responseCode = "409",
      description = "The incident is no longer open, or does not allow this decision")
  public Uni<Void> resumeWorkflowExecution(
      @PathParam("onboardingId") String onboardingId,
      @PathParam("commandId") String commandId,
      @Valid @NotNull IncidentDecisionRequest request) {
    return workflowExecutionService.resume(onboardingId, commandId, decision(request));
  }

  @POST
  @Path("/{onboardingId}/{commandId}/confirm-effect")
  @Consumes(MediaType.APPLICATION_JSON)
  @RolesAllowed("${onboarding-ms.workflow.operator-role}")
  @Operation(
      summary = "Confirm an email with an unknown outcome",
      description =
          "States that the email of the incident was delivered. It is not sent again and the "
              + "execution continues after it.",
      operationId = "confirmWorkflowEffect")
  @APIResponse(responseCode = "204", description = "Decision applied")
  @APIResponse(responseCode = "400", description = "The reason is missing or too long")
  @APIResponse(responseCode = "404", description = "The onboarding has no such command")
  @APIResponse(
      responseCode = "409",
      description = "The incident is no longer open, or does not allow this decision")
  public Uni<Void> confirmWorkflowEffect(
      @PathParam("onboardingId") String onboardingId,
      @PathParam("commandId") String commandId,
      @Valid @NotNull IncidentDecisionRequest request) {
    return workflowExecutionService.confirmEffect(onboardingId, commandId, decision(request));
  }

  @POST
  @Path("/{onboardingId}/{commandId}/close")
  @Consumes(MediaType.APPLICATION_JSON)
  @RolesAllowed("${onboarding-ms.workflow.operator-role}")
  @Operation(
      summary = "Close a workflow execution stopped by an incident",
      description =
          "The command is abandoned and the onboarding becomes FAILED, unless it has already "
              + "ended. It cannot be resumed any more.",
      operationId = "closeWorkflowExecution")
  @APIResponse(responseCode = "204", description = "Decision applied")
  @APIResponse(responseCode = "400", description = "The reason is missing or too long")
  @APIResponse(responseCode = "404", description = "The onboarding has no such command")
  @APIResponse(
      responseCode = "409",
      description = "The incident is no longer open, or does not allow this decision")
  public Uni<Void> closeWorkflowExecution(
      @PathParam("onboardingId") String onboardingId,
      @PathParam("commandId") String commandId,
      @Valid @NotNull IncidentDecisionRequest request) {
    return workflowExecutionService.close(onboardingId, commandId, decision(request));
  }

  private OperatorDecision decision(IncidentDecisionRequest request) {
    return new OperatorDecision(operatorIdentity.requiredOperatorId(), request.getReason());
  }
}
