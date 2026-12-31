package it.pagopa.selfcare.workflow.definition;

import static it.pagopa.selfcare.workflow.definition.WorkflowValue.ACTIVATED_AT;
import static it.pagopa.selfcare.workflow.definition.WorkflowValue.CONTRACT;
import static it.pagopa.selfcare.workflow.definition.WorkflowValue.CONTRACT_TOKEN;
import static it.pagopa.selfcare.workflow.definition.WorkflowValue.DELEGATION_ID;
import static it.pagopa.selfcare.workflow.definition.WorkflowValue.INSTITUTION_ID;

import java.util.Set;

/**
 * Closed catalog of the steps. A name is a contract: changing its inputs, outputs or business
 * effect requires a new constant, because pinned definitions run on the code deployed today.
 */
public enum StepCode {
  // Documents and email
  CREATE_AGGREGATES_CSV(Kind.DOCUMENT),
  BUILD_ATTACHMENTS(Kind.DOCUMENT, Set.of(), Set.of(), Set.of(), true),
  BUILD_CONTRACT(
      Kind.CONTRACT,
      Set.of(),
      Set.of(CONTRACT),
      Set.of(StepCondition.INSTITUTION_IS_NOT_PG),
      false),
  SAVE_TOKEN_WITH_CONTRACT(
      Kind.CONTRACT,
      Set.of(CONTRACT),
      Set.of(CONTRACT_TOKEN),
      Set.of(StepCondition.INSTITUTION_IS_NOT_PG),
      false),
  SEND_CONTRACT_MAIL(Kind.CONTRACT, Set.of(CONTRACT_TOKEN), Set.of()),
  SEND_APPROVED_REGISTRATION_MAIL(Kind.CONTRACT, Set.of(CONTRACT_TOKEN), Set.of()),
  SEND_REGISTRATION_RECEIPT(Kind.MAIL),
  SEND_APPROVAL_REQUEST(Kind.MAIL),
  SEND_PT_APPROVAL_REQUEST(Kind.MAIL),
  NOTIFY_USERS(Kind.MAIL),
  NOTIFY_REQUESTER_IF_PRESENT(Kind.MAIL),
  NOTIFY_MANAGING_INSTITUTION(Kind.MAIL),
  SEND_COMPLETION_MAIL(
      Kind.ACTIVATION, Set.of(), Set.of(), Set.of(StepCondition.IMPORT_MAIL_REQUESTED), false),

  // Domain changes
  CREATE_INSTITUTION(Kind.ACTIVATION, Set.of(), Set.of(INSTITUTION_ID)),
  RESOLVE_AGGREGATOR_INSTITUTION(Kind.ACTIVATION, Set.of(), Set.of(INSTITUTION_ID)),
  CREATE_ONBOARDING(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  CREATE_DELEGATION(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of(DELEGATION_ID)),
  CREATE_USERS(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  CREATE_AGGREGATE_USERS(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  SYNC_PRODUCT_USERS(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  PROCESS_AGGREGATES(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  CREATE_TEST_PRODUCT_ONBOARDINGS(Kind.ACTIVATION, Set.of(INSTITUTION_ID), Set.of()),
  STORE_ACTIVATED_AT(Kind.ACTIVATION, Set.of(), Set.of(ACTIVATED_AT)),
  UPDATE_EXPIRY(Kind.DOCUMENT),
  ACTIVATE_CONTRACT(Kind.ACTIVATION),
  CLEAR_CONTRACT_UPDATE_FLAG(Kind.ACTIVATION, Set.of(ACTIVATED_AT), Set.of()),
  OVERRIDE_PENDING_ONBOARDINGS(Kind.ACTIVATION),

  /** Run by the engine after a rejection. A definition cannot contain it. */
  SEND_REJECTION_MAIL(Kind.INTERNAL);

  private enum Kind {
    DOCUMENT,
    CONTRACT,
    MAIL,
    ACTIVATION,
    INTERNAL
  }

  private final Kind kind;
  private final Set<WorkflowValue> needs;
  private final Set<WorkflowValue> produces;
  private final Set<StepCondition> allowedConditions;
  private final boolean optionalAllowed;

  StepCode(Kind kind) {
    this(kind, Set.of(), Set.of());
  }

  StepCode(Kind kind, Set<WorkflowValue> needs, Set<WorkflowValue> produces) {
    this(kind, needs, produces, Set.of(), false);
  }

  StepCode(
      Kind kind,
      Set<WorkflowValue> needs,
      Set<WorkflowValue> produces,
      Set<StepCondition> allowedConditions,
      boolean optionalAllowed) {
    this.kind = kind;
    this.needs = needs;
    this.produces = produces;
    this.allowedConditions = allowedConditions;
    this.optionalAllowed = optionalAllowed;
  }

  public Set<WorkflowValue> needs() {
    return needs;
  }

  public Set<WorkflowValue> produces() {
    return produces;
  }

  public Set<StepCondition> allowedConditions() {
    return allowedConditions;
  }

  /** Whether {@code onFailure: CONTINUE} is accepted. */
  public boolean isOptionalAllowed() {
    return optionalAllowed;
  }

  /** Whether a definition can contain the step. */
  public boolean isDefinable() {
    return kind != Kind.INTERNAL;
  }

  /** Steps that make the onboarding effective: accepted only in a transition to COMPLETED. */
  public boolean isActivation() {
    return kind == Kind.ACTIVATION;
  }

  /** Steps that produce or send the contract. */
  public boolean isContract() {
    return kind == Kind.CONTRACT;
  }
}
