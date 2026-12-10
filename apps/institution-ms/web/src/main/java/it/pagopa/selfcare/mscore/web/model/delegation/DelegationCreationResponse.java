package it.pagopa.selfcare.mscore.web.model.delegation;

import com.fasterxml.jackson.annotation.JsonInclude;
import it.pagopa.selfcare.mscore.constant.DelegationState;
import it.pagopa.selfcare.mscore.web.util.DecryptIfUuid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * Response of the APIs that create a delegation. It has the same fields as {@link DelegationResponse}, but its type
 * also includes MEMBERSHIP and RECIPIENT, so that {@link DelegationResponse} of the read APIs stays unchanged.
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DelegationCreationResponse {

    @NotBlank
    private String id;
    @NotBlank
    private String institutionId;
    @NotBlank
    private String institutionName;
    private String institutionRootName;
    @NotNull
    private DelegationCreationTypeResource type;
    @NotBlank
    private String productId;
    @DecryptIfUuid
    private String taxCode;
    private String institutionType;
    @NotBlank
    private String brokerId;
    @DecryptIfUuid
    private String brokerTaxCode;
    private String brokerType;
    private String brokerName;
    private DelegationState status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private Boolean isTest;

}
