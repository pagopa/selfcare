package it.pagopa.selfcare.onboarding.worker.client;

import it.pagopa.selfcare.onboarding.client.RestClientErrorMapper;
import it.pagopa.selfcare.onboarding.client.auth.AuthenticationPropagationHeadersFactory;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.annotation.RegisterClientHeaders;
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/** Workflow endpoints of product. */
@ApplicationScoped
@Path("/")
@Produces(MediaType.APPLICATION_JSON)
@RegisterRestClient(configKey = "product-workflows")
@RegisterClientHeaders(AuthenticationPropagationHeadersFactory.class)
@RegisterProvider(RestClientErrorMapper.class)
public interface WorkflowDefinitionApi {

  /** Returns the raw JSON: the shared strict reader is the only parser of a definition. */
  @GET
  @Path("/workflow-definitions/{definitionId}/versions/{definitionVersion}")
  String getWorkflowDefinition(
      @PathParam("definitionId") String definitionId,
      @PathParam("definitionVersion") int definitionVersion);

  @GET
  @Path("/product/{productId}/workflow-bindings/{workflowType}")
  WorkflowBinding getWorkflowBinding(
      @PathParam("productId") String productId, @PathParam("workflowType") String workflowType);
}
