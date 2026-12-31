package it.pagopa.selfcare.onboarding.worker.execution;

/** Version of the plan assigned to an onboarding. */
public record PinnedPlan(String source, String definitionId, Integer definitionVersion) {}
