package it.pagopa.selfcare.contractscrm.model.dto.event;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

public record ContractDelegationEvent(
    UUID eventId,
    String institutionId,
    String productId,
    String contractId,
    @JsonProperty("membership_id") String membershipId,
    @JsonProperty("recipient_id") String recipientId,
    Instant updatedAt) {}
