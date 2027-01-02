package it.pagopa.selfcare.workflow.plan;

import static it.pagopa.selfcare.workflow.definition.SigningOutcome.ALL_SIGNATURES_COLLECTED;
import static it.pagopa.selfcare.workflow.definition.SigningOutcome.MANAGING_INSTITUTION_NEXT;
import static it.pagopa.selfcare.workflow.definition.SigningOutcome.MORE_SIGNATURES_REQUIRED;
import static it.pagopa.selfcare.workflow.definition.StepCode.*;
import static it.pagopa.selfcare.workflow.definition.StepCondition.IMPORT_MAIL_REQUESTED;
import static it.pagopa.selfcare.workflow.definition.StepCondition.INSTITUTION_IS_NOT_PG;
import static it.pagopa.selfcare.workflow.definition.WorkflowEvent.APPROVAL_RECORDED;
import static it.pagopa.selfcare.workflow.definition.WorkflowEvent.PROCESSING_REQUESTED;
import static it.pagopa.selfcare.workflow.definition.WorkflowEvent.REQUEST_SUBMITTED;
import static it.pagopa.selfcare.workflow.definition.WorkflowEvent.SIGNATURE_RECORDED;
import static it.pagopa.selfcare.workflow.definition.WorkflowStatus.COMPLETED;
import static it.pagopa.selfcare.workflow.definition.WorkflowStatus.PENDING;
import static it.pagopa.selfcare.workflow.definition.WorkflowStatus.PENDING_IN_REVIEW;
import static it.pagopa.selfcare.workflow.definition.WorkflowStatus.REQUEST;
import static it.pagopa.selfcare.workflow.definition.WorkflowStatus.TOBEVALIDATED;

import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.definition.WorkflowStep;
import it.pagopa.selfcare.workflow.definition.WorkflowTransition;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Plans written in Java, equivalent to the executors of the Function App. They let the runtime
 * change before the plan source does. A pinned version must stay available: change a plan by adding
 * a version, not by editing it.
 */
public final class JavaWorkflowPlans {

  public static final int VERSION = 1;

  private static final List<WorkflowStep> REQUEST_CONTRACT =
      steps(
          BUILD_CONTRACT,
          SAVE_TOKEN_WITH_CONTRACT,
          SEND_CONTRACT_MAIL,
          NOTIFY_USERS,
          NOTIFY_REQUESTER_IF_PRESENT);

  private static final List<WorkflowStep> COMPLETE_ONBOARDING =
      steps(
          CREATE_INSTITUTION,
          CREATE_ONBOARDING,
          STORE_ACTIVATED_AT,
          CREATE_USERS,
          CREATE_TEST_PRODUCT_ONBOARDINGS,
          SEND_COMPLETION_MAIL,
          OVERRIDE_PENDING_ONBOARDINGS);

  private static final List<WorkflowStep> COMPLETE_AGGREGATOR =
      steps(
          CREATE_INSTITUTION,
          CREATE_ONBOARDING,
          STORE_ACTIVATED_AT,
          PROCESS_AGGREGATES,
          CREATE_USERS,
          SEND_COMPLETION_MAIL,
          OVERRIDE_PENDING_ONBOARDINGS);

  private static final List<WorkflowStep> AFTER_APPROVAL =
      steps(
          BUILD_CONTRACT,
          SAVE_TOKEN_WITH_CONTRACT,
          SEND_APPROVED_REGISTRATION_MAIL,
          UPDATE_EXPIRY,
          NOTIFY_USERS,
          NOTIFY_REQUESTER_IF_PRESENT);

  private static final List<WorkflowStep> REQUEST_USERS_CONTRACT =
      steps(BUILD_CONTRACT, SAVE_TOKEN_WITH_CONTRACT, SEND_CONTRACT_MAIL);

  private JavaWorkflowPlans() {}

  public static String definitionId(WorkflowFamily family) {
    return family.name().toLowerCase(Locale.ROOT).replace('_', '-');
  }

  public static WorkflowDefinition plan(String tenantId, WorkflowFamily family) {
    return new WorkflowDefinition(
        WorkflowDefinition.CURRENT_SCHEMA_VERSION,
        tenantId,
        definitionId(family),
        VERSION,
        family,
        entryStates(family),
        transitions(family));
  }

  private static List<WorkflowStatus> entryStates(WorkflowFamily family) {
    if (family.requiresProcessingRequested()) {
      return List.of(PENDING);
    }
    return family.allowsProcessingRequested() ? List.of(REQUEST, PENDING) : List.of(REQUEST);
  }

  private static List<WorkflowTransition> transitions(WorkflowFamily family) {
    return switch (family) {
      case CONTRACT_REGISTRATION ->
          List.of(
              on(REQUEST, REQUEST_SUBMITTED, REQUEST_CONTRACT, PENDING),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_ONBOARDING, COMPLETED));
      case CONTRACT_WITH_COUNTERSIGNATURE -> countersignature();
      case FOR_APPROVE ->
          List.of(
              on(REQUEST, REQUEST_SUBMITTED, steps(SEND_APPROVAL_REQUEST), TOBEVALIDATED),
              on(TOBEVALIDATED, APPROVAL_RECORDED, AFTER_APPROVAL, PENDING),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_ONBOARDING, COMPLETED));
      case FOR_APPROVE_GPU ->
          List.of(
              on(
                  REQUEST,
                  REQUEST_SUBMITTED,
                  List.of(
                      WorkflowStep.optional(BUILD_ATTACHMENTS),
                      WorkflowStep.of(SEND_APPROVAL_REQUEST)),
                  TOBEVALIDATED),
              on(TOBEVALIDATED, APPROVAL_RECORDED, AFTER_APPROVAL, PENDING),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_ONBOARDING, COMPLETED));
      case FOR_APPROVE_PT ->
          List.of(
              on(
                  REQUEST,
                  REQUEST_SUBMITTED,
                  steps(SEND_REGISTRATION_RECEIPT, SEND_PT_APPROVAL_REQUEST),
                  TOBEVALIDATED),
              on(TOBEVALIDATED, APPROVAL_RECORDED, COMPLETE_ONBOARDING, COMPLETED));
      case CONFIRMATION ->
          List.of(
              on(
                  REQUEST,
                  REQUEST_SUBMITTED,
                  List.of(
                      WorkflowStep.when(INSTITUTION_IS_NOT_PG, BUILD_CONTRACT),
                      WorkflowStep.when(INSTITUTION_IS_NOT_PG, SAVE_TOKEN_WITH_CONTRACT)),
                  PENDING),
              on(PENDING, PROCESSING_REQUESTED, COMPLETE_ONBOARDING, COMPLETED),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_ONBOARDING, COMPLETED));
      case CONTRACT_REGISTRATION_AGGREGATOR ->
          List.of(
              on(
                  REQUEST,
                  REQUEST_SUBMITTED,
                  Stream.concat(steps(CREATE_AGGREGATES_CSV).stream(), REQUEST_CONTRACT.stream())
                      .toList(),
                  PENDING),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_AGGREGATOR, COMPLETED));
      case CONFIRMATION_AGGREGATOR ->
          List.of(
              on(
                  REQUEST,
                  REQUEST_SUBMITTED,
                  steps(CREATE_AGGREGATES_CSV, BUILD_CONTRACT, SAVE_TOKEN_WITH_CONTRACT),
                  PENDING),
              on(PENDING, SIGNATURE_RECORDED, COMPLETE_AGGREGATOR, COMPLETED));
      case CONFIRMATION_AGGREGATE ->
          processing(
              CREATE_INSTITUTION,
              CREATE_ONBOARDING,
              CREATE_DELEGATION,
              CREATE_USERS,
              STORE_ACTIVATED_AT,
              CREATE_TEST_PRODUCT_ONBOARDINGS);
      case INCREMENT_REGISTRATION_AGGREGATOR ->
          processing(
              RESOLVE_AGGREGATOR_INSTITUTION, PROCESS_AGGREGATES, CREATE_USERS, STORE_ACTIVATED_AT);
      case IMPORT ->
          List.of(
              on(
                  PENDING,
                  PROCESSING_REQUESTED,
                  List.of(
                      WorkflowStep.of(CREATE_INSTITUTION),
                      WorkflowStep.of(CREATE_ONBOARDING),
                      WorkflowStep.of(STORE_ACTIVATED_AT),
                      WorkflowStep.of(CREATE_USERS),
                      WorkflowStep.when(IMPORT_MAIL_REQUESTED, SEND_COMPLETION_MAIL)),
                  COMPLETED));
      case IMPORT_AGGREGATION ->
          processing(
              CREATE_INSTITUTION,
              CREATE_ONBOARDING,
              STORE_ACTIVATED_AT,
              PROCESS_AGGREGATES,
              CREATE_USERS,
              SEND_COMPLETION_MAIL);
      case USERS -> usersWithContract(CREATE_USERS, STORE_ACTIVATED_AT, SEND_COMPLETION_MAIL);
      case USERS_EA ->
          usersWithContract(
              CREATE_USERS, CREATE_AGGREGATE_USERS, STORE_ACTIVATED_AT, SEND_COMPLETION_MAIL);
      case USERS_PG -> processing(CREATE_USERS, STORE_ACTIVATED_AT);
      case CONTRACT_UPDATE ->
          usersWithContract(
              SYNC_PRODUCT_USERS,
              STORE_ACTIVATED_AT,
              ACTIVATE_CONTRACT,
              SEND_COMPLETION_MAIL,
              OVERRIDE_PENDING_ONBOARDINGS,
              CLEAR_CONTRACT_UPDATE_FLAG);
    };
  }

  private static List<WorkflowTransition> countersignature() {
    List<WorkflowStep> notifyNext = steps(NOTIFY_MANAGING_INSTITUTION);
    return List.of(
        on(REQUEST, REQUEST_SUBMITTED, REQUEST_CONTRACT, PENDING),
        signature(PENDING, MORE_SIGNATURES_REQUIRED, List.of(), PENDING),
        signature(PENDING, MANAGING_INSTITUTION_NEXT, notifyNext, PENDING_IN_REVIEW),
        signature(PENDING_IN_REVIEW, MANAGING_INSTITUTION_NEXT, notifyNext, PENDING_IN_REVIEW),
        signature(PENDING_IN_REVIEW, ALL_SIGNATURES_COLLECTED, COMPLETE_ONBOARDING, COMPLETED));
  }

  private static List<WorkflowTransition> usersWithContract(StepCode... afterSignature) {
    return List.of(
        on(REQUEST, REQUEST_SUBMITTED, REQUEST_USERS_CONTRACT, PENDING),
        on(PENDING, SIGNATURE_RECORDED, steps(afterSignature), COMPLETED));
  }

  private static List<WorkflowTransition> processing(StepCode... codes) {
    return List.of(on(PENDING, PROCESSING_REQUESTED, steps(codes), COMPLETED));
  }

  private static List<WorkflowStep> steps(StepCode... codes) {
    return Stream.of(codes).map(WorkflowStep::of).toList();
  }

  private static WorkflowTransition on(
      WorkflowStatus from, WorkflowEvent event, List<WorkflowStep> steps, WorkflowStatus to) {
    return new WorkflowTransition(from, event, null, steps, to);
  }

  private static WorkflowTransition signature(
      WorkflowStatus from, SigningOutcome outcome, List<WorkflowStep> steps, WorkflowStatus to) {
    return new WorkflowTransition(from, SIGNATURE_RECORDED, outcome, steps, to);
  }
}
