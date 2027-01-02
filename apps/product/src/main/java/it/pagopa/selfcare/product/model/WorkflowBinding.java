package it.pagopa.selfcare.product.model;

import io.quarkus.mongodb.panache.common.MongoEntity;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.bson.codecs.pojo.annotations.BsonId;

/**
 * Definition used by new onboardings of a product and workflow type. Existing onboardings keep the
 * version pinned when they were created. Without a definition the current Java plan applies.
 */
@Data
@Builder
@MongoEntity(collection = "workflowBindings")
@AllArgsConstructor
@NoArgsConstructor
public class WorkflowBinding {

  @BsonId private String id;

  private String tenantId;

  private String productId;

  private WorkflowFamily workflowType;

  private String definitionId;

  private Integer definitionVersion;

  private long revision;

  /** Every activation, rollback and removal, oldest first. */
  private List<WorkflowBindingChange> history;

  public static String documentId(String tenantId, String productId, WorkflowFamily workflowType) {
    return tenantId + ":" + productId + ":" + workflowType;
  }

  public boolean isActive() {
    return definitionId != null && definitionVersion != null;
  }
}
