package it.pagopa.selfcare.workflow.definition;

/** Values exchanged between the steps of one transition. */
public enum WorkflowValue {
  CONTRACT("contract"),
  CONTRACT_TOKEN("contractToken"),
  INSTITUTION_ID("institutionId"),
  DELEGATION_ID("delegationId"),
  ACTIVATED_AT("activatedAt");

  private final String key;

  WorkflowValue(String key) {
    this.key = key;
  }

  public String key() {
    return key;
  }
}
