package it.pagopa.selfcare.product.repository;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.mongodb.panache.reactive.ReactivePanacheMongoRepositoryBase;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.model.WorkflowBinding;
import it.pagopa.selfcare.product.model.WorkflowBindingChange;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class WorkflowBindingRepository
    implements ReactivePanacheMongoRepositoryBase<WorkflowBinding, String> {

  @Inject TenantContext tenantContext;

  public Uni<WorkflowBinding> findBinding(String productId, WorkflowFamily workflowType) {
    String tenantId = tenantContext.requiredTenantId();
    return find(
            "_id = ?1 and tenantId = ?2",
            WorkflowBinding.documentId(tenantId, productId, workflowType),
            tenantId)
        .firstResult();
  }

  /**
   * Changes the definition and records the change in the same write, so that no change is without
   * its audit record.
   *
   * @return false if someone else changed the binding after it was read
   */
  public Uni<Boolean> apply(WorkflowBinding current, WorkflowBindingChange change) {
    return mongoCollection()
        .updateOne(
            Filters.and(
                Filters.eq("_id", current.getId()),
                Filters.eq("tenantId", tenantContext.requiredTenantId()),
                Filters.eq("revision", current.getRevision())),
            Updates.combine(
                Updates.set("definitionId", change.getDefinitionId()),
                Updates.set("definitionVersion", change.getDefinitionVersion()),
                Updates.set("revision", change.getRevision()),
                Updates.push("history", change)))
        .map(result -> result.getMatchedCount() == 1);
  }
}
