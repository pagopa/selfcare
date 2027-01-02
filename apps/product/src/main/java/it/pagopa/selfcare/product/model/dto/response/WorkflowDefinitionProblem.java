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
public class WorkflowDefinitionProblem {
  private String title;
  private Integer status;
  private String detail;
  private List<Violation> violations;

  @Data
  @Builder
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Violation {
    private Integer rule;
    private String path;
    private String message;
  }
}
