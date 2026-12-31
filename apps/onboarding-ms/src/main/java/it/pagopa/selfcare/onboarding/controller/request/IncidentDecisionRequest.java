package it.pagopa.selfcare.onboarding.controller.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

@Data
public class IncidentDecisionRequest {

  @NotBlank
  @Size(max = 500)
  @Schema(description = "Why the operator takes this decision. Without personal data.")
  private String reason;
}
