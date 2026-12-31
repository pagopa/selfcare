package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.workflow.definition.StepCode;
import java.util.Map;

/** Handlers of related steps. */
public interface ActivityGroup {

  Map<StepCode, StepHandler> handlers();
}
