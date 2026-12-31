package it.pagopa.selfcare.product.controller;

import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.exception.ResourceNotFoundException;
import it.pagopa.selfcare.product.model.dto.request.WorkflowBindingRequest;
import it.pagopa.selfcare.product.model.dto.response.Problem;
import it.pagopa.selfcare.product.model.dto.response.WorkflowBindingResponse;
import it.pagopa.selfcare.product.service.WorkflowBindingService;
import it.pagopa.selfcare.product.util.OperatorIdentity;
import it.pagopa.selfcare.security.tenant.EffectiveTenant;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.owasp.encoder.Encode;

@Authenticated
@Path("/product/{productId}/workflow-bindings/{workflowType}")
@Tag(name = "WorkflowDefinition")
public class WorkflowBindingController {

  private final WorkflowBindingService workflowBindingService;
  private final EffectiveTenant effectiveTenant;
  private final OperatorIdentity operatorIdentity;

  public WorkflowBindingController(
      WorkflowBindingService workflowBindingService,
      EffectiveTenant effectiveTenant,
      OperatorIdentity operatorIdentity) {
    this.workflowBindingService = workflowBindingService;
    this.effectiveTenant = effectiveTenant;
    this.operatorIdentity = operatorIdentity;
  }

  @GET
  @Produces(MediaType.APPLICATION_JSON)
  @Operation(
      summary = "Get the workflow definition used by new onboardings",
      description =
          "Returns the definition bound to the product and workflow type, without any admission "
              + "check. Not found means that new onboardings use the default plan.",
      operationId = "getWorkflowBinding")
  @APIResponses(
      value = {
        @APIResponse(
            responseCode = "200",
            description = "Active binding",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = WorkflowBindingResponse.class))),
        @APIResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "404",
            description = "No active binding",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "500",
            description = "Internal Server Error",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class)))
      })
  public Uni<WorkflowBindingResponse> getWorkflowBinding(
      @Parameter(name = "tenantId", description = EffectiveTenant.QUERY_DESCRIPTION)
          @QueryParam("tenantId")
          String tenantId,
      @PathParam("productId") String productId,
      @PathParam("workflowType") WorkflowFamily workflowType) {
    effectiveTenant.bindToContext(tenantId);
    return workflowBindingService
        .findActive(productId, workflowType)
        .onItem()
        .ifNull()
        .failWith(
            () ->
                new ResourceNotFoundException(
                    String.format(
                        "No workflow binding for product %s and type %s",
                        Encode.forJava(productId), workflowType)));
  }

  @PUT
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  @RolesAllowed("${product-ms.workflow.activator-role}")
  @Operation(
      summary = "Bind a published workflow definition to a product",
      description =
          "Selects the definition version for new onboardings only. Use the same operation with "
              + "the previous version to roll back. Every change is recorded with its author.",
      operationId = "bindWorkflowDefinition")
  @APIResponses(
      value = {
        @APIResponse(
            responseCode = "200",
            description = "Bound",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = WorkflowBindingResponse.class))),
        @APIResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "403",
            description = "Operator not authorized",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "404",
            description = "Product or definition version not found",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "409",
            description = "Binding changed by someone else",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "500",
            description = "Internal Server Error",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class)))
      })
  public Uni<WorkflowBindingResponse> bindWorkflowDefinition(
      @Parameter(name = "tenantId", description = EffectiveTenant.QUERY_DESCRIPTION)
          @QueryParam("tenantId")
          String tenantId,
      @PathParam("productId") String productId,
      @PathParam("workflowType") WorkflowFamily workflowType,
      @Valid @NotNull WorkflowBindingRequest request) {
    effectiveTenant.bindToContext(tenantId);
    return workflowBindingService.bind(
        productId, workflowType, request, operatorIdentity.requiredOperatorId());
  }

  @DELETE
  @RolesAllowed("${product-ms.workflow.activator-role}")
  @Operation(
      summary = "Remove the workflow definition of a product",
      description =
          "New onboardings return to the default plan. Existing onboardings keep their version. "
              + "The history of the binding is preserved.",
      operationId = "unbindWorkflowDefinition")
  @APIResponses(
      value = {
        @APIResponse(responseCode = "204", description = "Removed"),
        @APIResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "403",
            description = "Operator not authorized",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "404",
            description = "Binding not found",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "409",
            description = "Binding changed by someone else",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "500",
            description = "Internal Server Error",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class)))
      })
  public Uni<Void> unbindWorkflowDefinition(
      @Parameter(name = "tenantId", description = EffectiveTenant.QUERY_DESCRIPTION)
          @QueryParam("tenantId")
          String tenantId,
      @PathParam("productId") String productId,
      @PathParam("workflowType") WorkflowFamily workflowType,
      @Parameter(description = "Why the definition is removed, recorded in the history")
          @QueryParam("reason")
          @NotBlank
          @Size(max = 500)
          String reason) {
    effectiveTenant.bindToContext(tenantId);
    return workflowBindingService.unbind(
        productId, workflowType, reason, operatorIdentity.requiredOperatorId());
  }
}
