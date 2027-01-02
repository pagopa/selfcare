package it.pagopa.selfcare.onboarding.controller;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.quarkus.test.InjectMock;
import io.quarkus.test.common.http.TestHTTPEndpoint;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.jwt.Claim;
import io.quarkus.test.security.jwt.JwtSecurity;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionResponse;
import it.pagopa.selfcare.onboarding.controller.response.WorkflowExecutionsResponse;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService;
import it.pagopa.selfcare.onboarding.service.WorkflowExecutionService.OperatorDecision;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@QuarkusTest
@TestHTTPEndpoint(WorkflowExecutionController.class)
class WorkflowExecutionControllerTest {

  private static final OperatorDecision DECISION =
      new OperatorDecision("operator-id", "service restored");

  @InjectMock WorkflowExecutionService service;

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  void getWorkflowExecutions() {
    WorkflowExecutionResponse execution = new WorkflowExecutionResponse();
    execution.setStatus("NEEDS_REVIEW");
    when(service.findExecutions(null, 0, 20))
        .thenReturn(
            Uni.createFrom().item(new WorkflowExecutionsResponse(1L, List.of(execution))));

    given()
        .get()
        .then()
        .statusCode(200)
        .body("count", equalTo(1))
        .body("items[0].status", equalTo("NEEDS_REVIEW"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"?size=101", "?size=0", "?page=-1"})
  @TestSecurity(user = "operator", roles = "SUPPORT")
  void getWorkflowExecutions_checksThePage(String query) {
    given().get(query).then().statusCode(400);

    verifyNoInteractions(service);
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void decisionsCarryTheOperatorAndTheReason() {
    when(service.resume(any(), any(), any())).thenReturn(Uni.createFrom().voidItem());
    when(service.confirmEffect(any(), any(), any())).thenReturn(Uni.createFrom().voidItem());
    when(service.close(any(), any(), any())).thenReturn(Uni.createFrom().voidItem());

    decide("resume", "service restored").statusCode(204);
    decide("confirm-effect", "service restored").statusCode(204);
    decide("close", "service restored").statusCode(204);

    verify(service).resume("onboarding-id", "command-id", DECISION);
    verify(service).confirmEffect("onboarding-id", "command-id", DECISION);
    verify(service).close("onboarding-id", "command-id", DECISION);
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void decisionOnAClosedIncidentIsAConflict() {
    when(service.resume(any(), any(), any()))
        .thenReturn(Uni.createFrom().failure(new ResourceConflictException("closed", "0047")));

    decide("resume", "service restored").statusCode(409).body("errors[0].code", equalTo("0047"));
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void decisionsNeedAReason() {
    decide("resume", " ").statusCode(400);

    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"resume", "confirm-effect", "close"})
  @TestSecurity(user = "reader", roles = "ADMIN")
  @JwtSecurity(claims = @Claim(key = "uid", value = "reader-id"))
  void decisionsNeedTheOperatorRole(String action) {
    decide(action, "service restored").statusCode(403);

    verifyNoInteractions(service);
  }

  @ParameterizedTest
  @ValueSource(strings = {"resume", "confirm-effect", "close"})
  @TestSecurity(user = "service", roles = "SUPPORT")
  @JwtSecurity(
      claims = {
        @Claim(key = "uid", value = "service-id"),
        @Claim(key = "token_use", value = "service")
      })
  void aServiceCannotDecide(String action) {
    decide(action, "service restored").statusCode(403);

    verifyNoInteractions(service);
  }

  private static ValidatableResponse decide(String action, String reason) {
    return given()
        .contentType(ContentType.JSON)
        .body("{\"reason\":\"" + reason + "\"}")
        .post("/onboarding-id/command-id/" + action)
        .then();
  }
}
