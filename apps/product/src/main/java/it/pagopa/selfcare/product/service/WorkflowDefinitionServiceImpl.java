package it.pagopa.selfcare.product.service;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.exception.ConflictException;
import it.pagopa.selfcare.product.exception.ResourceNotFoundException;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionPublishedResponse;
import it.pagopa.selfcare.product.repository.WorkflowDefinitionRepository;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionValidator;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.owasp.encoder.Encode;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = {@Inject})
public class WorkflowDefinitionServiceImpl implements WorkflowDefinitionService {

  private static final String ALREADY_PUBLISHED =
      "Version %s of definition %s is already published: publish a new version";
  private static final String NOT_FOUND = "Version %s of definition %s not found";

  private final WorkflowDefinitionRepository definitionRepository;
  private final TenantContext tenantContext;

  @Override
  public Uni<WorkflowDefinitionPublishedResponse> publish(String json, String actor) {
    WorkflowDefinition definition = WorkflowDefinitionJson.read(json);
    List<String> warnings = WorkflowDefinitionValidator.validate(definition);
    if (!tenantContext.requiredTenantId().equals(definition.tenantId())) {
      throw new InvalidWorkflowDefinitionException(
          List.of(
              new InvalidWorkflowDefinitionException.Violation(
                  1, "$.tenantId", "is not the tenant of the request")));
    }

    return definitionRepository
        .insert(definition, actor)
        .onFailure(WorkflowDefinitionServiceImpl::isDuplicateKey)
        .transform(
            failure ->
                new ConflictException(
                    String.format(
                        ALREADY_PUBLISHED,
                        definition.definitionVersion(),
                        definition.definitionId())))
        .invoke(
            () ->
                log.info(
                    "Workflow definition {} published by {}",
                    definition.documentId(),
                    Encode.forJava(actor)))
        .replaceWith(
            () ->
                WorkflowDefinitionPublishedResponse.builder()
                    .definitionId(definition.definitionId())
                    .definitionVersion(definition.definitionVersion())
                    .warnings(warnings)
                    .build());
  }

  @Override
  public Uni<WorkflowDefinition> getVersion(String definitionId, int definitionVersion) {
    return definitionRepository
        .findVersion(definitionId, definitionVersion)
        .onItem()
        .ifNull()
        .failWith(
            () ->
                new ResourceNotFoundException(
                    String.format(NOT_FOUND, definitionVersion, Encode.forJava(definitionId))));
  }

  static boolean isDuplicateKey(Throwable failure) {
    return failure instanceof MongoWriteException exception
        && exception.getError().getCategory() == ErrorCategory.DUPLICATE_KEY;
  }
}
