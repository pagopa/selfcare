package it.pagopa.selfcare.auth.controller;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.endsWith;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.ValidatableResponse;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.auth.client.IamMsApi;
import it.pagopa.selfcare.auth.model.UserClaims;
import it.pagopa.selfcare.auth.service.SessionService;
import it.pagopa.selfcare.auth.util.SamlTestIdp;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openapi.quarkus.iam_json.model.SaveUserRequest;

/** Replays the XSW proof of concept against the real {@code POST /saml/acs}. */
@QuarkusTest
@TestProfile(SamlSignatureWrappingAttackTest.TestIdpProfile.class)
class SamlSignatureWrappingAttackTest {

  private static final String VICTIM = "victim@legit.it";
  private static final String ATTACKER = "attacker@evil.it";
  private static final String SAML_NS = "urn:oasis:names:tc:SAML:2.0:assertion";
  private static final String SIGNED_ASSERTION = "<saml2:Assertion";

  @InjectMock SessionService sessionService;
  @RestClient @InjectMock IamMsApi iamApi;

  @ConfigProperty(name = "test.saml.idp.private-key")
  String idpPrivateKey;

  @ConfigProperty(name = "saml.idp.cert")
  String idpCertificate;

  private String signedResponse;

  @BeforeEach
  void loginOnIdp() throws Exception {
    when(sessionService.generateSessionTokenInternal(any(UserClaims.class)))
        .thenAnswer(
            call ->
                Uni.createFrom()
                    .item("token-of-" + call.getArgument(0, UserClaims.class).getEmail()));
    when(iamApi.saveIAMUser(any(SaveUserRequest.class), any()))
        .thenAnswer(
            call -> {
              var saved = new org.openapi.quarkus.iam_json.model.UserClaims();
              saved.setEmail(call.getArgument(0, SaveUserRequest.class).getEmail());
              return Uni.createFrom().item(saved);
            });
    signedResponse = new SamlTestIdp(idpPrivateKey, idpCertificate).login(VICTIM);
  }

  @Test
  void untouchedResponse_authenticatesTheSignedUser() {
    postToAcs(signedResponse)
        .statusCode(303)
        .header("Location", endsWith("#token=token-of-" + VICTIM));
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          unsigned NameID  | <saml2:NameID xmlns:saml2="%1$s">%2$s</saml2:NameID>
          forged assertion | <saml2:Assertion xmlns:saml2="%1$s" ID="_forged" Version="2.0"><saml2:Subject><saml2:NameID>%2$s</saml2:NameID></saml2:Subject></saml2:Assertion>
          """)
  void elementInjectedBeforeTheSignedAssertion_isRejected(String description, String injected) {
    postToAcs(injectBeforeSignedAssertion(injected.formatted(SAML_NS, ATTACKER))).statusCode(400);

    verifyNoInteractions(sessionService, iamApi);
  }

  private String injectBeforeSignedAssertion(String xml) {
    assertTrue(signedResponse.contains(SIGNED_ASSERTION));
    return signedResponse.replace(SIGNED_ASSERTION, xml + SIGNED_ASSERTION);
  }

  private static ValidatableResponse postToAcs(String xml) {
    return given()
        .header("X-Tenant-Id", "AR")
        .redirects()
        .follow(false)
        .formParam("SAMLResponse", SamlTestIdp.encode(xml))
        .post("/saml/acs")
        .then();
  }

  /** The key goes through the configuration because Quarkus may load this class twice. */
  public static class TestIdpProfile implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      try {
        SamlTestIdp idp = SamlTestIdp.create();
        return Map.of(
            "test.saml.idp.private-key", idp.privateKey(),
            "saml.idp.cert", idp.certificate(),
            "saml.idp.entity-id", SamlTestIdp.IDP_ENTITY_ID,
            "saml.sp.entity-id", SamlTestIdp.SP_ENTITY_ID,
            "saml.sp.acs.url", SamlTestIdp.ACS_URL,
            "saml.time.interval", "60");
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }
  }
}
