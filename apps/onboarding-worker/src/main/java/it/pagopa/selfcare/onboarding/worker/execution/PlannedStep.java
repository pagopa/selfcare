package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.execution.ExecutionFields;
import org.bson.Document;

/**
 * Step of a selected transition.
 *
 * @param applies result of the step condition, evaluated only once
 */
public record PlannedStep(StepCode code, boolean applies, boolean optional) {

  private static final String APPLIES = "applies";
  private static final String OPTIONAL = "optional";

  public static PlannedStep of(StepCode code) {
    return new PlannedStep(code, true, false);
  }

  Document toDocument() {
    return new Document(ExecutionFields.STEP, code.name())
        .append(APPLIES, applies)
        .append(OPTIONAL, optional);
  }

  static PlannedStep fromDocument(Document document) {
    return new PlannedStep(
        StepCode.valueOf(document.getString(ExecutionFields.STEP)),
        document.getBoolean(APPLIES),
        document.getBoolean(OPTIONAL));
  }
}
