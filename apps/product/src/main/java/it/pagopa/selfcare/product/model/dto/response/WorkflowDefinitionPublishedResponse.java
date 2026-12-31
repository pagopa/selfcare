package it.pagopa.selfcare.product.model.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowDefinitionPublishedResponse {
  private String definitionId;
  private Integer definitionVersion;

  /** Points to check that do not prevent the publication. */
  private List<String> warnings;
}
