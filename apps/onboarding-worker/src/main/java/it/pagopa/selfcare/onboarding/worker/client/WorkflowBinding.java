package it.pagopa.selfcare.onboarding.worker.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WorkflowBinding(String definitionId, Integer definitionVersion) {}
