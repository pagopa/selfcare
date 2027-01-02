package it.pagopa.selfcare.workflow.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

import it.pagopa.selfcare.workflow.definition.SigningOutcome;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowEvent;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.definition.WorkflowStatus;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class WorkflowPlansTest {

  @ParameterizedTest
  @EnumSource(WorkflowFamily.class)
  void javaPlansMatchThePublishedDefinitions(WorkflowFamily family) {
    assertEquals(
        BundledDefinitions.load("AR", family), JavaWorkflowPlans.plan("AR", family));
  }

  @ParameterizedTest
  @CsvSource({
    "1, 3, 1, MORE_SIGNATURES_REQUIRED",
    "2, 3, 1, MANAGING_INSTITUTION_NEXT",
    "1, 3, 2, MANAGING_INSTITUTION_NEXT",
    "3, 3, 1, ALL_SIGNATURES_COLLECTED",
    "4, 3, 1, ALL_SIGNATURES_COLLECTED",
    ", , 0, ALL_SIGNATURES_COLLECTED",
    ", 2, 1, MANAGING_INSTITUTION_NEXT"
  })
  void decidesWhoSignsNext(Integer step, Integer required, int managing, SigningOutcome expected) {
    assertEquals(expected, SigningOutcome.decide(step, required, managing));
  }

  @Test
  void selectsTheTransitionOfTheSigningOutcome() {
    WorkflowDefinition plan =
        JavaWorkflowPlans.plan("AR", WorkflowFamily.CONTRACT_WITH_COUNTERSIGNATURE);

    TransitionResolver.Selection selection =
        TransitionResolver.resolve(
            plan,
            WorkflowStatus.PENDING,
            WorkflowEvent.SIGNATURE_RECORDED,
            () -> SigningOutcome.MANAGING_INSTITUTION_NEXT);

    assertEquals(2, selection.index());
    assertEquals(WorkflowStatus.PENDING_IN_REVIEW, selection.transition().to());
    assertEquals(SigningOutcome.MANAGING_INSTITUTION_NEXT, selection.outcome());
    assertThrows(
        NoMatchingTransitionException.class,
        () ->
            TransitionResolver.resolve(
                plan,
                WorkflowStatus.PENDING,
                WorkflowEvent.SIGNATURE_RECORDED,
                () -> SigningOutcome.ALL_SIGNATURES_COLLECTED));
  }

  @Test
  void readsTheSigningDecisionOnlyWhenNeeded() {
    WorkflowDefinition plan = JavaWorkflowPlans.plan("PNPG", WorkflowFamily.USERS_PG);

    TransitionResolver.Selection selection =
        TransitionResolver.resolve(
            plan,
            WorkflowStatus.PENDING,
            WorkflowEvent.PROCESSING_REQUESTED,
            () -> fail("not needed"));

    assertEquals(
        List.of(StepCode.CREATE_USERS, StepCode.STORE_ACTIVATED_AT),
        selection.transition().steps().stream().map(step -> step.step()).toList());
    assertThrows(
        NoMatchingTransitionException.class,
        () ->
            TransitionResolver.resolve(
                plan, WorkflowStatus.PENDING, WorkflowEvent.SIGNATURE_RECORDED, () -> null));
  }

  @Test
  void childIdsAreStableAndDistinct() {
    String id = WorkflowIds.childOnboardingId("parent", "12345678901", "A1");

    assertEquals(id, WorkflowIds.childOnboardingId("parent", "12345678901", "A1"));
    assertNotEquals(id, WorkflowIds.childOnboardingId("parent", "12345678901A", "1"));
    assertNotEquals(id, WorkflowIds.childOnboardingId("parent", "12345678901", null));
    assertNotEquals(
        WorkflowIds.childOnboardingId("parent", "12345678901", ""),
        WorkflowIds.childOnboardingId("parent", "12345678901", null));
  }
}
