package it.pagopa.selfcare.product.exception.handler;

import it.pagopa.selfcare.product.exception.*;
import it.pagopa.selfcare.product.model.dto.response.Problem;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionProblem;
import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.NotAllowedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;
import org.apache.http.HttpStatus;
import org.jboss.resteasy.reactive.RestResponse;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@ApplicationScoped
public class ExceptionHandler {

  public static final String SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER =
      "Something has gone wrong in the server";
  public static final String FORBIDDEN = "Forbidden";
  public static final String CONFLICT = "Conflict";
  public static final String PREFIX_LOGGER = "{}: {}";
  private static final Logger LOGGER = LoggerFactory.getLogger(ExceptionHandler.class);

  @PostConstruct
  void init() {
    LOGGER.info("ExceptionHandler initialized - Exception mappers are active");
  }

  @ServerExceptionMapper
  public RestResponse<String> toResponse(InvalidRequestException exception) {
    LOGGER.warn(PREFIX_LOGGER, SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER, exception.getMessage());
    return RestResponse.status(Response.Status.BAD_REQUEST, exception.getMessage());
  }

  @ServerExceptionMapper
  public Response toResponse(InvalidWorkflowDefinitionException exception) {
    LOGGER.warn("Workflow definition refused: {} violations", exception.violations().size());
    WorkflowDefinitionProblem problem =
        WorkflowDefinitionProblem.builder()
            .title("Bad Request")
            .detail("The workflow definition is not valid")
            .status(Response.Status.BAD_REQUEST.getStatusCode())
            .violations(
                exception.violations().stream()
                    .map(
                        violation ->
                            WorkflowDefinitionProblem.Violation.builder()
                                .rule(violation.rule())
                                .path(violation.path())
                                .message(violation.message())
                                .build())
                    .toList())
            .build();
    return Response.status(Response.Status.BAD_REQUEST)
        .type("application/problem+json")
        .entity(problem)
        .build();
  }

  @ServerExceptionMapper
  public RestResponse<String> toResponse(Exception exception) {
    LOGGER.error(PREFIX_LOGGER, SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER, exception.getMessage());
    return RestResponse.status(
        Response.Status.INTERNAL_SERVER_ERROR, SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER);
  }

  /**
   * Intercepts the NotFoundException thrown by JAX-RS when conversion of a @QueryParam
   * or @PathParam fails (e.g., invalid value for an enum). In this case, the framework throws a
   * NotFoundException with the generic message "HTTP 404 Not Found" without indicating which
   * parameter caused the issue; this mapper logs a more meaningful message and returns 400 Bad
   * Request.
   */
  @ServerExceptionMapper
  public Response toResponse(NotFoundException exception) {
    LOGGER.warn(
        "Invalid or unrecognized request parameter - likely an unknown enum value in a @QueryParam/@PathParam. Cause: {}",
        exception.getMessage());
    Problem problem =
        Problem.builder()
            .title("Bad Request")
            .detail(
                "One or more query or path parameters contain an invalid value. Please check the allowed values for enum parameters.")
            .status(Response.Status.BAD_REQUEST.getStatusCode())
            .build();
    return Response.status(Response.Status.BAD_REQUEST)
        .type("application/problem+json")
        .entity(problem)
        .build();
  }

  @ServerExceptionMapper
  public Response toResponse(ResourceNotFoundException exception) {
    LOGGER.warn(PREFIX_LOGGER, SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER, exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(), null, HttpStatus.SC_NOT_FOUND, exception.getMessage(), null);
    return Response.status(Response.Status.NOT_FOUND).entity(problem).build();
  }

  @ServerExceptionMapper
  public Response toResponse(ForbiddenException exception) {
    LOGGER.warn(PREFIX_LOGGER, FORBIDDEN, exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(), null, HttpStatus.SC_FORBIDDEN, exception.getMessage(), null);
    return Response.status(Response.Status.FORBIDDEN).entity(problem).build();
  }

  @ServerExceptionMapper
  public Response toResponse(InternalException exception) {
    LOGGER.error(PREFIX_LOGGER, SOMETHING_HAS_GONE_WRONG_IN_THE_SERVER, exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(),
            null,
            HttpStatus.SC_INTERNAL_SERVER_ERROR,
            exception.getMessage(),
            null);
    return Response.status(Response.Status.INTERNAL_SERVER_ERROR).entity(problem).build();
  }

  @ServerExceptionMapper
  public Response toResponse(ConflictException exception) {
    LOGGER.error(PREFIX_LOGGER, CONFLICT, exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(), null, HttpStatus.SC_CONFLICT, exception.getMessage(), null);
    return Response.status(Response.Status.CONFLICT).entity(problem).build();
  }

  @ServerExceptionMapper
  public Response toResponse(UnimplementedException exception) {
    LOGGER.error(PREFIX_LOGGER, "Unimplemented endpoint", exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(),
            null,
            HttpStatus.SC_NOT_IMPLEMENTED,
            exception.getMessage(),
            null);
    return Response.status(Response.Status.NOT_IMPLEMENTED).entity(problem).build();
  }

  @ServerExceptionMapper
  public Response toResponse(NotAllowedException exception) {
    LOGGER.error(PREFIX_LOGGER, "Unimplemented endpoint", exception.getMessage());
    Problem problem =
        new Problem(
            exception.getMessage(),
            null,
            HttpStatus.SC_METHOD_NOT_ALLOWED,
            exception.getMessage(),
            null);
    return Response.status(Response.Status.METHOD_NOT_ALLOWED).entity(problem).build();
  }
}
