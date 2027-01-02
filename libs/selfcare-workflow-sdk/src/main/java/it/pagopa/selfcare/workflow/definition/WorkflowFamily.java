package it.pagopa.selfcare.workflow.definition;

/**
 * Domain families, with the policies that a definition cannot disable. The names match {@code
 * WorkflowType} of selfcare-onboarding-sdk-common. {@code USERS_IMPORT} has no workflow.
 */
public enum WorkflowFamily {
  CONTRACT_REGISTRATION(Policy.SIGNATURE, Processing.FORBIDDEN),
  CONTRACT_WITH_COUNTERSIGNATURE(Policy.COUNTERSIGNATURE, Processing.FORBIDDEN),
  FOR_APPROVE(Policy.APPROVAL_AND_SIGNATURE, Processing.FORBIDDEN),
  FOR_APPROVE_GPU(Policy.APPROVAL_AND_SIGNATURE, Processing.FORBIDDEN),
  FOR_APPROVE_PT(Policy.APPROVAL, Processing.FORBIDDEN),
  CONFIRMATION(Policy.SIGNATURE, Processing.ALLOWED),
  CONTRACT_REGISTRATION_AGGREGATOR(Policy.SIGNATURE, Processing.FORBIDDEN),
  CONFIRMATION_AGGREGATOR(Policy.SIGNATURE, Processing.FORBIDDEN),
  CONFIRMATION_AGGREGATE(Policy.NONE, Processing.REQUIRED),
  INCREMENT_REGISTRATION_AGGREGATOR(Policy.NONE, Processing.REQUIRED),
  IMPORT(Policy.NONE, Processing.REQUIRED),
  IMPORT_AGGREGATION(Policy.NONE, Processing.REQUIRED),
  USERS(Policy.SIGNATURE, Processing.FORBIDDEN, true),
  USERS_EA(Policy.SIGNATURE, Processing.FORBIDDEN, true),
  USERS_PG(Policy.NONE, Processing.REQUIRED, true),
  CONTRACT_UPDATE(Policy.SIGNATURE, Processing.FORBIDDEN, true);

  private enum Policy {
    NONE,
    SIGNATURE,
    COUNTERSIGNATURE,
    APPROVAL,
    APPROVAL_AND_SIGNATURE
  }

  private enum Processing {
    FORBIDDEN,
    ALLOWED,
    REQUIRED
  }

  private final Policy policy;
  private final Processing processing;
  private final boolean institutionIdStored;

  WorkflowFamily(Policy policy, Processing processing) {
    this(policy, processing, false);
  }

  WorkflowFamily(Policy policy, Processing processing, boolean institutionIdStored) {
    this.policy = policy;
    this.processing = processing;
    this.institutionIdStored = institutionIdStored;
  }

  public boolean requiresApproval() {
    return policy == Policy.APPROVAL || policy == Policy.APPROVAL_AND_SIGNATURE;
  }

  /** Not applied to an onboarding created in {@code PENDING}. */
  public boolean requiresSignature() {
    return policy == Policy.SIGNATURE
        || policy == Policy.COUNTERSIGNATURE
        || policy == Policy.APPROVAL_AND_SIGNATURE;
  }

  public boolean requiresSigningDecision() {
    return policy == Policy.COUNTERSIGNATURE;
  }

  public boolean allowsProcessingRequested() {
    return processing != Processing.FORBIDDEN;
  }

  public boolean requiresProcessingRequested() {
    return processing == Processing.REQUIRED;
  }

  /** onboarding-ms copies the institution of the referenced onboarding when it creates these. */
  public boolean isInstitutionIdStored() {
    return institutionIdStored;
  }
}
