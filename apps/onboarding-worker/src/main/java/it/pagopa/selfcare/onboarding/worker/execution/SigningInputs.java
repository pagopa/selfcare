package it.pagopa.selfcare.onboarding.worker.execution;

import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import org.bson.Document;

/** Inputs of the signing decision, kept with its outcome to explain it later. */
public record SigningInputs(int signingStep, int requiredSignatures, int managingInstitutions) {

  public SigningOutcome decide() {
    return SigningOutcome.decide(signingStep, requiredSignatures, managingInstitutions);
  }

  Document toDocument() {
    return new Document("signingStep", signingStep)
        .append("requiredSignatures", requiredSignatures)
        .append("managingInstitutions", managingInstitutions);
  }
}
