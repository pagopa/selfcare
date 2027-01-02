package it.pagopa.selfcare.product.service;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.exception.ConflictException;
import it.pagopa.selfcare.product.exception.InvalidRequestException;
import it.pagopa.selfcare.product.exception.ResourceNotFoundException;
import it.pagopa.selfcare.product.model.WorkflowBinding;
import it.pagopa.selfcare.product.model.WorkflowBindingChange;
import it.pagopa.selfcare.product.model.dto.request.WorkflowBindingRequest;
import it.pagopa.selfcare.product.model.dto.response.WorkflowBindingResponse;
import it.pagopa.selfcare.product.repository.ProductRepository;
import it.pagopa.selfcare.product.repository.WorkflowBindingRepository;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.owasp.encoder.Encode;

@Slf4j
@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = {@Inject})
public class WorkflowBindingServiceImpl implements WorkflowBindingService {

  private static final String PRODUCT_NOT_FOUND = "Product %s not found";
  private static final String BINDING_NOT_FOUND = "No workflow binding for product %s and type %s";
  private static final String WRONG_TYPE = "Definition %s is for workflow type %s, not %s";
  private static final String CONCURRENT_CHANGE =
      "The workflow binding of product %s and type %s was changed by someone else";

  private final WorkflowBindingRepository bindingRepository;
  private final WorkflowDefinitionService definitionService;
  private final ProductRepository productRepository;
  private final TenantContext tenantContext;

  @Override
  public Uni<WorkflowBindingResponse> findActive(String productId, WorkflowFamily workflowType) {
    return bindingRepository
        .findBinding(productId, workflowType)
        .map(
            binding ->
                binding == null || !binding.isActive()
                    ? null
                    : response(binding.getDefinitionId(), binding.getDefinitionVersion()));
  }

  @Override
  public Uni<WorkflowBindingResponse> bind(
      String productId, WorkflowFamily workflowType, WorkflowBindingRequest request, String actor) {
    return requireProduct(productId)
        .chain(
            () ->
                definitionService.getVersion(
                    request.getDefinitionId(), request.getDefinitionVersion()))
        .invoke(
            definition -> {
              if (definition.workflowType() != workflowType) {
                throw new InvalidRequestException(
                    String.format(
                        WRONG_TYPE,
                        definition.definitionId(),
                        definition.workflowType(),
                        workflowType));
              }
            })
        .chain(() -> bindingRepository.findBinding(productId, workflowType))
        .chain(
            current ->
                change(
                    productId,
                    workflowType,
                    current,
                    request.getDefinitionId(),
                    request.getDefinitionVersion(),
                    request.getReason(),
                    actor))
        .replaceWith(() -> response(request.getDefinitionId(), request.getDefinitionVersion()));
  }

  @Override
  public Uni<Void> unbind(
      String productId, WorkflowFamily workflowType, String reason, String actor) {
    return bindingRepository
        .findBinding(productId, workflowType)
        .onItem()
        .ifNull()
        .failWith(
            () ->
                new ResourceNotFoundException(
                    String.format(BINDING_NOT_FOUND, Encode.forJava(productId), workflowType)))
        .chain(current -> change(productId, workflowType, current, null, null, reason, actor));
  }

  private Uni<Void> requireProduct(String productId) {
    return productRepository
        .findProductById(productId)
        .onItem()
        .ifNull()
        .failWith(
            () ->
                new ResourceNotFoundException(
                    String.format(PRODUCT_NOT_FOUND, Encode.forJava(productId))))
        .replaceWithVoid();
  }

  private Uni<Void> change(
      String productId,
      WorkflowFamily workflowType,
      WorkflowBinding current,
      String definitionId,
      Integer definitionVersion,
      String reason,
      String actor) {
    if (current != null
        && Objects.equals(current.getDefinitionId(), definitionId)
        && Objects.equals(current.getDefinitionVersion(), definitionVersion)) {
      return Uni.createFrom().voidItem();
    }

    WorkflowBindingChange change =
        WorkflowBindingChange.builder()
            .revision(current == null ? 1 : current.getRevision() + 1)
            .previousDefinitionId(current == null ? null : current.getDefinitionId())
            .previousDefinitionVersion(current == null ? null : current.getDefinitionVersion())
            .definitionId(definitionId)
            .definitionVersion(definitionVersion)
            .reason(reason)
            .changedBy(actor)
            .changedAt(Instant.now())
            .build();

    return write(productId, workflowType, current, change)
        .invoke(
            applied -> {
              if (!applied) {
                throw new ConflictException(
                    String.format(CONCURRENT_CHANGE, Encode.forJava(productId), workflowType));
              }
              log.info(
                  "Workflow binding changed: product {}, type {}, from {}:{} to {}:{}, by {}",
                  Encode.forJava(productId),
                  workflowType,
                  change.getPreviousDefinitionId(),
                  change.getPreviousDefinitionVersion(),
                  Encode.forJava(String.valueOf(definitionId)),
                  definitionVersion,
                  Encode.forJava(actor));
            })
        .replaceWithVoid();
  }

  private Uni<Boolean> write(
      String productId,
      WorkflowFamily workflowType,
      WorkflowBinding current,
      WorkflowBindingChange change) {
    if (current != null) {
      return bindingRepository.apply(current, change);
    }
    String tenantId = tenantContext.requiredTenantId();
    return bindingRepository
        .persist(
            WorkflowBinding.builder()
                .id(WorkflowBinding.documentId(tenantId, productId, workflowType))
                .tenantId(tenantId)
                .productId(productId)
                .workflowType(workflowType)
                .definitionId(change.getDefinitionId())
                .definitionVersion(change.getDefinitionVersion())
                .revision(change.getRevision())
                .history(List.of(change))
                .build())
        .replaceWith(true)
        .onFailure(WorkflowDefinitionServiceImpl::isDuplicateKey)
        .recoverWithItem(false);
  }

  private static WorkflowBindingResponse response(String definitionId, Integer definitionVersion) {
    return WorkflowBindingResponse.builder()
        .definitionId(definitionId)
        .definitionVersion(definitionVersion)
        .build();
  }
}
