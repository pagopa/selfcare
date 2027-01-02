package it.pagopa.selfcare.product.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowBindingRequest {

  @NotBlank private String definitionId;

  @NotNull @Positive private Integer definitionVersion;

  @NotBlank
  @Size(max = 500)
  private String reason;
}
