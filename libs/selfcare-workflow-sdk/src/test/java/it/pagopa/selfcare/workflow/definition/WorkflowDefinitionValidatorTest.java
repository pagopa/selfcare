package it.pagopa.selfcare.workflow.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException.Violation;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class WorkflowDefinitionValidatorTest {

  private static final String COMPLETE =
      "{\"from\":\"PENDING\",\"on\":\"SIGNATURE_RECORDED\","
          + "\"steps\":[{\"step\":\"CREATE_INSTITUTION\"},{\"step\":\"CREATE_ONBOARDING\"}],"
          + "\"to\":\"COMPLETED\"}";
  private static final String REQUEST =
      "{\"from\":\"REQUEST\",\"on\":\"REQUEST_SUBMITTED\","
          + "\"steps\":[{\"step\":\"NOTIFY_USERS\"}],\"to\":\"PENDING\"}";

  @ParameterizedTest
  @EnumSource(WorkflowFamily.class)
  void acceptsTheCurrentWorkflows(WorkflowFamily family) {
    List<String> warnings =
        WorkflowDefinitionValidator.validate(BundledDefinitions.load("AR", family));

    List<String> expected =
        family == WorkflowFamily.CONTRACT_WITH_COUNTERSIGNATURE
            ? List.of(
                "SIGNATURE_RECORDED in PENDING has no transition for ALL_SIGNATURES_COLLECTED",
                "SIGNATURE_RECORDED in PENDING_IN_REVIEW has no transition for"
                    + " MORE_SIGNATURES_REQUIRED")
            : List.of();
    assertEquals(expected, warnings);
  }

  static Stream<Arguments> invalidDefinitions() {
    UnaryOperator<String> complete = steps -> transition("PENDING", "SIGNATURE_RECORDED", steps, "COMPLETED");
    return Stream.of(
        invalid(
            "entry without its first event",
            2,
            "CONFIRMATION",
            "REQUEST\",\"PENDING",
            REQUEST,
            COMPLETE),
        invalid("two matches", 3, "CONTRACT_REGISTRATION", "REQUEST", REQUEST, COMPLETE, COMPLETE),
        invalid(
            "conditional and unconditional matches",
            3,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            COMPLETE,
            COMPLETE.replace("\"steps\"", "\"when\":\"ALL_SIGNATURES_COLLECTED\",\"steps\"")),
        invalid(
            "unreachable status",
            4,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            COMPLETE,
            transition("PENDING_IN_REVIEW", "SIGNATURE_RECORDED", "\"NOTIFY_USERS\"", "PENDING")),
        invalid("COMPLETED unreachable", 4, "CONTRACT_REGISTRATION", "REQUEST", REQUEST),
        invalid(
            "empty shortcut",
            5,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            transition("REQUEST", "REQUEST_SUBMITTED", "", "PENDING"),
            COMPLETE),
        invalid(
            "missing input",
            6,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            complete.apply("\"CREATE_ONBOARDING\"")),
        invalid(
            "input from a conditional step",
            6,
            "CONFIRMATION",
            "REQUEST",
            transition(
                "REQUEST",
                "REQUEST_SUBMITTED",
                "\"BUILD_CONTRACT\",\"when\":\"INSTITUTION_IS_NOT_PG\"},"
                    + "{\"step\":\"SAVE_TOKEN_WITH_CONTRACT\"",
                "PENDING"),
            COMPLETE),
        invalid(
            "condition not accepted",
            7,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            complete.apply("\"CREATE_INSTITUTION\",\"when\":\"IMPORT_MAIL_REQUESTED\"")),
        invalid(
            "failure hidden on a mandatory step",
            7,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            complete.apply(
                "\"CREATE_INSTITUTION\"},{\"step\":\"CREATE_USERS\",\"onFailure\":\"CONTINUE\"")),
        invalid(
            "processing instead of signature",
            8,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            REQUEST,
            COMPLETE,
            transition("PENDING", "PROCESSING_REQUESTED", "\"NOTIFY_USERS\"", "PENDING")),
        invalid(
            "missing approval",
            8,
            "FOR_APPROVE",
            "REQUEST",
            REQUEST,
            COMPLETE),
        invalid(
            "contract before approval",
            8,
            "FOR_APPROVE_PT",
            "REQUEST",
            transition("REQUEST", "REQUEST_SUBMITTED", "\"BUILD_CONTRACT\"", "TOBEVALIDATED"),
            transition(
                "TOBEVALIDATED", "APPROVAL_RECORDED", "\"CREATE_INSTITUTION\"", "COMPLETED")),
        invalid(
            "completion without signature",
            8,
            "CONFIRMATION",
            "REQUEST",
            transition("REQUEST", "REQUEST_SUBMITTED", "\"CREATE_INSTITUTION\"", "COMPLETED")),
        invalid(
            "institution created before the signature",
            8,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            transition("REQUEST", "REQUEST_SUBMITTED", "\"CREATE_INSTITUTION\"", "PENDING"),
            COMPLETE),
        invalid(
            "countersignature without decision",
            8,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            COMPLETE),
        invalid(
            "completion with missing signatures",
            8,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            COMPLETE.replace("\"steps\"", "\"when\":\"MORE_SIGNATURES_REQUIRED\",\"steps\"")),
        invalid(
            "approval in place of the missing signatures",
            8,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            transition("PENDING", "SIGNATURE_RECORDED", "\"NOTIFY_USERS\"", "TOBEVALIDATED")
                .replace("\"steps\"", "\"when\":\"MORE_SIGNATURES_REQUIRED\",\"steps\""),
            transition(
                "TOBEVALIDATED", "APPROVAL_RECORDED", "\"CREATE_INSTITUTION\"", "COMPLETED")),
        invalid(
            "entry that cannot be completed",
            4,
            "CONFIRMATION",
            "REQUEST\",\"PENDING",
            REQUEST,
            transition("PENDING", "PROCESSING_REQUESTED", "\"CREATE_INSTITUTION\"", "COMPLETED")),
        invalid(
            "outcome that cannot be completed",
            4,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            COMPLETE.replace("\"steps\"", "\"when\":\"ALL_SIGNATURES_COLLECTED\",\"steps\""),
            transition(
                    "PENDING",
                    "SIGNATURE_RECORDED",
                    "\"NOTIFY_MANAGING_INSTITUTION\"",
                    "PENDING_IN_REVIEW")
                .replace("\"steps\"", "\"when\":\"MANAGING_INSTITUTION_NEXT\",\"steps\"")),
        invalid(
            "second approval of the same onboarding",
            4,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            transition("PENDING", "SIGNATURE_RECORDED", "\"NOTIFY_USERS\"", "TOBEVALIDATED")
                .replace("\"steps\"", "\"when\":\"MORE_SIGNATURES_REQUIRED\",\"steps\""),
            transition("TOBEVALIDATED", "APPROVAL_RECORDED", "\"NOTIFY_USERS\"", "PENDING"),
            COMPLETE.replace("\"steps\"", "\"when\":\"ALL_SIGNATURES_COLLECTED\",\"steps\"")),
        invalid(
            "return to the request",
            4,
            "CONTRACT_WITH_COUNTERSIGNATURE",
            "REQUEST",
            REQUEST,
            transition("PENDING", "SIGNATURE_RECORDED", "\"NOTIFY_USERS\"", "REQUEST")
                .replace("\"steps\"", "\"when\":\"MORE_SIGNATURES_REQUIRED\",\"steps\""),
            COMPLETE.replace("\"steps\"", "\"when\":\"ALL_SIGNATURES_COLLECTED\",\"steps\"")),
        invalid(
            "aggregate users without their delegation",
            6,
            "CONFIRMATION_AGGREGATE",
            "PENDING",
            transition(
                "PENDING",
                "PROCESSING_REQUESTED",
                "\"CREATE_INSTITUTION\"},{\"step\":\"CREATE_USERS\"",
                "COMPLETED")),
        invalid(
            "users before the delegation",
            6,
            "IMPORT",
            "PENDING",
            transition(
                "PENDING",
                "PROCESSING_REQUESTED",
                "\"CREATE_INSTITUTION\"},{\"step\":\"CREATE_USERS\"},{\"step\":\"CREATE_DELEGATION\"",
                "COMPLETED")),
        invalid(
            "import that waits for a request",
            8,
            "IMPORT",
            "REQUEST",
            transition("REQUEST", "REQUEST_SUBMITTED", "\"CREATE_INSTITUTION\"", "COMPLETED")),
        invalid(
            "repeated step",
            9,
            "CONTRACT_REGISTRATION",
            "REQUEST",
            transition(
                "REQUEST",
                "REQUEST_SUBMITTED",
                "\"NOTIFY_USERS\"},{\"step\":\"NOTIFY_USERS\"",
                "PENDING"),
            COMPLETE));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidDefinitions")
  void rejects(String name, int rule, String json) {
    WorkflowDefinition definition = WorkflowDefinitionJson.read(json);

    InvalidWorkflowDefinitionException exception =
        assertThrows(
            InvalidWorkflowDefinitionException.class,
            () -> WorkflowDefinitionValidator.validate(definition));

    assertEquals(
        List.of(rule),
        exception.violations().stream().map(Violation::rule).distinct().toList(),
        exception.getMessage());
  }

  @Test
  void rejectsAnIdentityThatBreaksTheDocumentId() {
    WorkflowDefinition definition =
        WorkflowDefinitionJson.read(
            definition("CONTRACT_REGISTRATION", "REQUEST", REQUEST, COMPLETE)
                .replace("\"test\"", "\"a:b\""));

    assertThrows(
        InvalidWorkflowDefinitionException.class,
        () -> WorkflowDefinitionValidator.validate(definition));
  }

  static Stream<String> malformedDocuments() {
    String valid = definition("CONTRACT_REGISTRATION", "REQUEST", REQUEST, COMPLETE);
    return Stream.of(
        "",
        "null",
        "{",
        valid + "{}",
        valid.replace("\"schemaVersion\"", "\"script\":\"x\",\"schemaVersion\""),
        valid.replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1"),
        valid.replace("\"definitionVersion\":1", "\"definitionVersion\":\"1\""),
        valid.replace("NOTIFY_USERS", "RUN_SCRIPT"),
        valid.replace("{\"step\":\"NOTIFY_USERS\"}", "\"NOTIFY_USERS\""),
        valid.replace("{\"step\":\"NOTIFY_USERS\"}", "null"),
        valid.replace("\"NOTIFY_USERS\"", "3"));
  }

  @ParameterizedTest
  @MethodSource("malformedDocuments")
  void readerRejects(String json) {
    assertThrows(
        InvalidWorkflowDefinitionException.class, () -> WorkflowDefinitionJson.read(json));
  }

  @Test
  void writesTheSameDocumentItReads() {
    WorkflowDefinition definition =
        BundledDefinitions.load("PNPG", WorkflowFamily.FOR_APPROVE_GPU);

    assertEquals(
        definition, WorkflowDefinitionJson.read(WorkflowDefinitionJson.write(definition)));
  }

  @Test
  void drawsTheDiagramForReviewers() {
    String diagram =
        WorkflowDiagram.of(
            BundledDefinitions.load("AR", WorkflowFamily.CONTRACT_WITH_COUNTERSIGNATURE));

    assertTrue(diagram.startsWith("stateDiagram-v2\n    [*] --> REQUEST\n"), diagram);
    assertTrue(
        diagram.contains(
            "    PENDING --> PENDING_IN_REVIEW: SIGNATURE_RECORDED, MANAGING_INSTITUTION_NEXT"
                + " (1 step)\n"),
        diagram);
  }

  private static Arguments invalid(
      String name, int rule, String family, String entry, String... transitions) {
    return Arguments.of(name, rule, definition(family, entry, transitions));
  }

  private static String definition(String family, String entry, String... transitions) {
    return "{\"schemaVersion\":1,\"tenantId\":\"AR\",\"definitionId\":\"test\","
        + "\"definitionVersion\":1,\"workflowType\":\""
        + family
        + "\",\"entryStates\":[\""
        + entry
        + "\"],\"transitions\":["
        + String.join(",", transitions)
        + "]}";
  }

  private static String transition(String from, String on, String step, String to) {
    String steps = step.isEmpty() ? "" : "{\"step\":" + step + "}";
    return "{\"from\":\"%s\",\"on\":\"%s\",\"steps\":[%s],\"to\":\"%s\"}"
        .formatted(from, on, steps, to);
  }
}
