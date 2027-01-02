package it.pagopa.selfcare.product.model;

import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Audit record of one change. Tenant and product are the ones of the binding that contains it. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class WorkflowBindingChange {

  private long revision;

  private String previousDefinitionId;

  private Integer previousDefinitionVersion;

  private String definitionId;

  private Integer definitionVersion;

  private String reason;

  private String changedBy;

  private Instant changedAt;
}
