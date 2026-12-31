package it.pagopa.selfcare.onboarding.worker.activity;

/** Implementation of a step. It can be repeated after a crash, so it must tolerate it. */
@FunctionalInterface
public interface StepHandler {

  StepOutcome run(StepContext context);
}
