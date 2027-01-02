package it.pagopa.selfcare.workflow.definition;

/** Conditions evaluated by the worker before the first step of a transition. */
public enum StepCondition {
  INSTITUTION_IS_NOT_PG,
  IMPORT_MAIL_REQUESTED
}
