package it.pagopa.selfcare.mscore.web.model.delegation;

import lombok.Data;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Data
public class DelegationRequest {

    @NotBlank
    private String from;
    @NotBlank
    private String to;
    @NotBlank
    private String institutionFromName;
    @NotBlank
    private String institutionToName;
    @NotBlank
    private String productId;
    @NotNull
    private DelegationCreationTypeResource type;

    private String institutionFromRootName;

}
