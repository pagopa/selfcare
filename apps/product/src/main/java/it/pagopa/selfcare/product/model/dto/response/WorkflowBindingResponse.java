package it.pagopa.selfcare.product.model.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Published definition that a new onboarding must pin. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowBindingResponse {
  private String definitionId;
  private Integer definitionVersion;
}
