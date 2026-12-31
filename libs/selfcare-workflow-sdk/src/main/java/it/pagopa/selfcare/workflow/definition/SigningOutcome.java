package it.pagopa.selfcare.workflow.definition;

/** Outcomes of the signing decision. Exactly one applies to every combination of inputs. */
public enum SigningOutcome {
  MORE_SIGNATURES_REQUIRED,
  MANAGING_INSTITUTION_NEXT,
  ALL_SIGNATURES_COLLECTED;

  /**
   * @param signingStep signatures already collected on the latest document, 1 when missing
   * @param requiredSignatures signatures required by the product, 1 when missing
   * @param managingInstitutions number of managing institutions that sign last
   */
  public static SigningOutcome decide(
      Integer signingStep, Integer requiredSignatures, int managingInstitutions) {
    int collected = signingStep == null ? 1 : signingStep;
    int required = requiredSignatures == null ? 1 : requiredSignatures;
    if (collected >= required) {
      return ALL_SIGNATURES_COLLECTED;
    }
    return collected < required - managingInstitutions
        ? MORE_SIGNATURES_REQUIRED
        : MANAGING_INSTITUTION_NEXT;
  }
}
