package it.pagopa.selfcare.product.controller;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.jwt.Claim;
import io.quarkus.test.security.jwt.JwtSecurity;
import io.restassured.http.ContentType;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.product.exception.ConflictException;
import it.pagopa.selfcare.product.exception.ResourceNotFoundException;
import it.pagopa.selfcare.product.model.dto.request.WorkflowBindingRequest;
import it.pagopa.selfcare.product.model.dto.response.WorkflowBindingResponse;
import it.pagopa.selfcare.product.model.dto.response.WorkflowDefinitionPublishedResponse;
import it.pagopa.selfcare.product.service.WorkflowBindingService;
import it.pagopa.selfcare.product.service.WorkflowDefinitionService;
import it.pagopa.selfcare.workflow.definition.InvalidWorkflowDefinitionException;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import java.util.List;
import org.junit.jupiter.api.Test;

@QuarkusTest
class WorkflowDefinitionControllerTest {

  private static final String BINDING_PATH = "/product/prod-test/workflow-bindings/FOR_APPROVE";
  private static final String BINDING_BODY =
      "{\"definitionId\":\"for-approve\",\"definitionVersion\":2,\"reason\":\"rollout\"}";

  @InjectMock WorkflowDefinitionService definitionService;
  @InjectMock WorkflowBindingService bindingService;

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void publish_passesRawDocumentAndOperatorOfTheToken() {
    String json = "{\"unknownField\":true}";
    when(definitionService.publish(json, "operator-id"))
        .thenReturn(
            Uni.createFrom()
                .item(new WorkflowDefinitionPublishedResponse("for-approve", 2, List.of("check"))));

    given()
        .contentType(ContentType.JSON)
        .body(json)
        .post("/workflow-definitions?tenantId=AR")
        .then()
        .statusCode(201)
        .body("definitionId", equalTo("for-approve"))
        .body("definitionVersion", equalTo(2))
        .body("warnings", hasItem("check"));
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void publish_returnsEveryViolation() {
    when(definitionService.publish(any(), any()))
        .thenThrow(
            new InvalidWorkflowDefinitionException(
                List.of(
                    new InvalidWorkflowDefinitionException.Violation(8, "$.transitions[0]", "x"),
                    new InvalidWorkflowDefinitionException.Violation(9, "$.transitions[1]", "y"))));

    given()
        .contentType(ContentType.JSON)
        .body("{}")
        .post("/workflow-definitions?tenantId=AR")
        .then()
        .statusCode(400)
        .contentType("application/problem+json")
        .body("violations.rule", equalTo(List.of(8, 9)))
        .body("violations[1].path", equalTo("$.transitions[1]"));
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void publish_returnsConflictForPublishedVersion() {
    when(definitionService.publish(any(), any()))
        .thenReturn(Uni.createFrom().failure(new ConflictException("published")));

    given()
        .contentType(ContentType.JSON)
        .body("{}")
        .post("/workflow-definitions?tenantId=AR")
        .then()
        .statusCode(409);
  }

  @Test
  @TestSecurity(user = "userJwt")
  @JwtSecurity(claims = @Claim(key = "uid", value = "user-id"))
  void writes_areForbiddenWithoutRole() {
    given()
        .contentType(ContentType.JSON)
        .body("{}")
        .post("/workflow-definitions?tenantId=AR")
        .then()
        .statusCode(403);
    given()
        .contentType(ContentType.JSON)
        .body(BINDING_BODY)
        .put(BINDING_PATH + "?tenantId=AR")
        .then()
        .statusCode(403);
    given().delete(BINDING_PATH + "?tenantId=AR&reason=x").then().statusCode(403);
    verifyNoInteractions(definitionService, bindingService);
  }

  @Test
  @TestSecurity(user = "worker", roles = "SUPPORT")
  @JwtSecurity(
      claims = {
        @Claim(key = "uid", value = "worker"),
        @Claim(key = "token_use", value = "service")
      })
  void writes_areForbiddenForServiceTokensWithTheRole() {
    given()
        .contentType(ContentType.JSON)
        .body("{}")
        .post("/workflow-definitions?tenantId=AR")
        .then()
        .statusCode(403);
    given()
        .contentType(ContentType.JSON)
        .body(BINDING_BODY)
        .put(BINDING_PATH + "?tenantId=AR")
        .then()
        .statusCode(403);
    given().delete(BINDING_PATH + "?tenantId=AR&reason=x").then().statusCode(403);
    verifyNoInteractions(definitionService, bindingService);
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "email", value = "operator@example.com"))
  void writes_areForbiddenWhenTheTokenDoesNotIdentifyTheOperator() {
    given().delete(BINDING_PATH + "?tenantId=AR&reason=x").then().statusCode(403);
    verifyNoInteractions(bindingService);
  }

  @Test
  void reads_requireAuthentication() {
    given().get("/workflow-definitions/for-approve/versions/1?tenantId=AR").then().statusCode(401);
    given().get(BINDING_PATH + "?tenantId=AR").then().statusCode(401);
  }

  @Test
  @TestSecurity(user = "userJwt")
  void getWorkflowDefinition_returnsTheDocumentReadableByTheWorker() {
    var definition = BundledDefinitions.load("AR", WorkflowFamily.FOR_APPROVE);
    when(definitionService.getVersion("for-approve", 1))
        .thenReturn(Uni.createFrom().item(definition));

    String body =
        given()
            .get("/workflow-definitions/for-approve/versions/1?tenantId=AR")
            .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .extract()
            .asString();

    assertEquals(definition, WorkflowDefinitionJson.read(body));
  }

  @Test
  @TestSecurity(user = "userJwt")
  void getWorkflowDefinition_returnsNotFound() {
    when(definitionService.getVersion(any(), anyInt()))
        .thenReturn(Uni.createFrom().failure(new ResourceNotFoundException("missing")));

    given().get("/workflow-definitions/for-approve/versions/9?tenantId=AR").then().statusCode(404);
  }

  @Test
  @TestSecurity(user = "userJwt")
  void getWorkflowBinding_returnsBindingOrNotFound() {
    when(bindingService.findActive("prod-test", WorkflowFamily.FOR_APPROVE))
        .thenReturn(Uni.createFrom().item(new WorkflowBindingResponse("for-approve", 2)))
        .thenReturn(Uni.createFrom().nullItem());

    given()
        .get(BINDING_PATH + "?tenantId=AR")
        .then()
        .statusCode(200)
        .body("definitionId", equalTo("for-approve"))
        .body("definitionVersion", equalTo(2));
    given().get(BINDING_PATH + "?tenantId=AR").then().statusCode(404);
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void bind_passesRequestAndOperator() {
    when(bindingService.bind(
            "prod-test",
            WorkflowFamily.FOR_APPROVE,
            new WorkflowBindingRequest("for-approve", 2, "rollout"),
            "operator-id"))
        .thenReturn(Uni.createFrom().item(new WorkflowBindingResponse("for-approve", 2)));

    given()
        .contentType(ContentType.JSON)
        .body(BINDING_BODY)
        .put(BINDING_PATH + "?tenantId=AR")
        .then()
        .statusCode(200)
        .body("definitionVersion", equalTo(2));
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void changes_requireReason() {
    given()
        .contentType(ContentType.JSON)
        .body("{\"definitionId\":\"for-approve\",\"definitionVersion\":2}")
        .put(BINDING_PATH + "?tenantId=AR")
        .then()
        .statusCode(400);
    given().delete(BINDING_PATH + "?tenantId=AR").then().statusCode(400);
    verifyNoInteractions(bindingService);
  }

  @Test
  @TestSecurity(user = "operator", roles = "SUPPORT")
  @JwtSecurity(claims = @Claim(key = "uid", value = "operator-id"))
  void unbind_returnsNoContent() {
    when(bindingService.unbind(
            eq("prod-test"), eq(WorkflowFamily.FOR_APPROVE), eq("rollback"), eq("operator-id")))
        .thenReturn(Uni.createFrom().voidItem());

    given().delete(BINDING_PATH + "?tenantId=AR&reason=rollback").then().statusCode(204);
  }
}
