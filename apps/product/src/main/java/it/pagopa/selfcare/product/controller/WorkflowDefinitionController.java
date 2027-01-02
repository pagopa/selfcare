package it.pagopa.selfcare.product.controller;

import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.model.dto.response.Problem;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionProblem;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionPublishedResponse;
import it.pagopa.selfcare.product.service.WorkflowDefinitionService;
import it.pagopa.selfcare.product.util.OperatorIdentity;
import it.pagopa.selfcare.security.tenant.EffectiveTenant;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Authenticated
@Path("/workflow-definitions")
@Tag(name = "WorkflowDefinition")
public class WorkflowDefinitionController {

  private final WorkflowDefinitionService workflowDefinitionService;
  private final EffectiveTenant effectiveTenant;
  private final OperatorIdentity operatorIdentity;

  public WorkflowDefinitionController(
      WorkflowDefinitionService workflowDefinitionService,
      EffectiveTenant effectiveTenant,
      OperatorIdentity operatorIdentity) {
    this.workflowDefinitionService = workflowDefinitionService;
    this.effectiveTenant = effectiveTenant;
    this.operatorIdentity = operatorIdentity;
  }

  /** The body is read as text because the application mapper ignores unknown fields. */
  @POST
  @Consumes(MediaType.APPLICATION_JSON)
  @Produces(MediaType.APPLICATION_JSON)
  @RolesAllowed("${product-ms.workflow.publisher-role}")
  @Operation(
      summary = "Publish a workflow definition version",
      description =
          "Validates the definition and stores it as an immutable version. A published version is "
              + "used only after it is bound to a product. A correction requires a new version.",
      operationId = "publishWorkflowDefinition")
  @APIResponses(
      value = {
        @APIResponse(
            responseCode = "201",
            description = "Published",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = WorkflowDefinitionPublishedResponse.class))),
        @APIResponse(
            responseCode = "400",
            description = "Definition not valid",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = WorkflowDefinitionProblem.class))),
        @APIResponse(
            responseCode = "403",
            description = "Operator not authorized",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "409",
            description = "Version already published",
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
  public Uni<Response> publishWorkflowDefinition(
      @Parameter(name = "tenantId", description = EffectiveTenant.QUERY_DESCRIPTION)
          @QueryParam("tenantId")
          String tenantId,
      @RequestBody(
              required = true,
              content = @Content(schema = @Schema(implementation = WorkflowDefinition.class)))
          String definition) {
    effectiveTenant.bindToContext(tenantId);
    return workflowDefinitionService
        .publish(definition, operatorIdentity.requiredOperatorId())
        .map(published -> Response.status(Response.Status.CREATED).entity(published).build());
  }

  @GET
  @Path("/{definitionId}/versions/{definitionVersion}")
  @Produces(MediaType.APPLICATION_JSON)
  @Operation(
      summary = "Get a workflow definition version",
      description =
          "Returns exactly the requested version. Another version is never returned in its place.",
      operationId = "getWorkflowDefinition")
  @APIResponses(
      value = {
        @APIResponse(
            responseCode = "200",
            description = "Published definition",
            content =
                @Content(
                    mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = WorkflowDefinition.class))),
        @APIResponse(
            responseCode = "400",
            description = "Bad Request",
            content =
                @Content(
                    mediaType = "application/problem+json",
                    schema = @Schema(implementation = Problem.class))),
        @APIResponse(
            responseCode = "404",
            description = "Version not found",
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
  public Uni<Response> getWorkflowDefinition(
      @Parameter(name = "tenantId", description = EffectiveTenant.QUERY_DESCRIPTION)
          @QueryParam("tenantId")
          String tenantId,
      @PathParam("definitionId") String definitionId,
      @PathParam("definitionVersion") int definitionVersion) {
    effectiveTenant.bindToContext(tenantId);
    return workflowDefinitionService
        .getVersion(definitionId, definitionVersion)
        .map(definition -> Response.ok(WorkflowDefinitionJson.write(definition)).build());
  }
}
