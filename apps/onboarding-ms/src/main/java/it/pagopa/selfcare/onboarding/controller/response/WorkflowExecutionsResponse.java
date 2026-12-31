package it.pagopa.selfcare.onboarding.controller.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowExecutionsResponse {
  private Long count;
  private List<WorkflowExecutionResponse> items;
}
