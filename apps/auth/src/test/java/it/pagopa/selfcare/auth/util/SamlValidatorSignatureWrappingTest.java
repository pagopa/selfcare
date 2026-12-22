package it.pagopa.selfcare.auth.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import it.pagopa.selfcare.auth.exception.SamlSignatureException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.apache.xml.security.signature.XMLSignature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Attacks and invalid contents, starting from a genuinely signed SAML response. */
class SamlValidatorSignatureWrappingTest {

  private static final String SAML = "urn:oasis:names:tc:SAML:2.0:assertion";
  private static final String SAMLP = "urn:oasis:names:tc:SAML:2.0:protocol";
  private static final String DSIG = "http://www.w3.org/2000/09/xmldsig#";
  private static final String SIGNED_USER = "user@example.com";
  private static final String FORGED_USER = "admin@example.com";
  private static final long INTERVAL_SECONDS = 60;
  private static SamlTestIdp idp;

  private final SamlValidator samlValidator = new SamlValidator();

  @BeforeAll
  static void setUp() throws Exception {
    idp = SamlTestIdp.create();
  }

  @Test
  void signedResponse_returnsSignedUser() throws Exception {
    assertEquals(Map.of(SamlValidator.INTERNAL_ID, SIGNED_USER), validate(signedResponse()));
  }

  @Test
  void nameIdInSubjectConfirmation_isNotTheAuthenticatedUser() throws Exception {
    Document doc = unsignedResponse();
    Element subject = first(doc, SAML, "Subject");
    Element confirmation = first(doc, SAML, "SubjectConfirmation");
    confirmation.insertBefore(
        nameId(doc, "confirming-entity@example.com"), confirmation.getFirstChild());
    subject.insertBefore(confirmation, subject.getFirstChild());

    assertEquals(Map.of(SamlValidator.INTERNAL_ID, SIGNED_USER), validate(sign(doc)));
  }

  @Test
  void signedAssertionWithoutNameId_isRejected() throws Exception {
    Document doc = unsignedResponse();
    Element nameId = first(doc, SAML, "NameID");
    nameId.getParentNode().removeChild(nameId);
    Document signed = sign(doc);

    assertThrows(SamlSignatureException.class, () -> validate(signed));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("wrappingAttacks")
  void wrappedResponse_isRejected(String description, Consumer<Document> attack) throws Exception {
    Document doc = signedResponse();
    attack.accept(doc);

    assertThrows(SamlSignatureException.class, () -> validate(doc));
  }

  @Test
  void assertionNestedInTheSignedOne_isRejectedEvenIfSigned() throws Exception {
    Document doc = unsignedResponse();
    Element advice = doc.createElementNS(SAML, "saml2:Advice");
    advice.appendChild(forgedAssertion(doc, "_nested"));
    first(doc, SAML, "Conditions").getParentNode().appendChild(advice);

    assertRejected("Multiple assertions found in the SAML document", sign(doc));
  }

  @Test
  void multipleAssertions_areRejectedBeforeAnyOtherCheck() throws Exception {
    Document doc = signedResponse();
    response(doc).appendChild(forgedAssertion(doc, "_forged"));
    response(doc).setAttribute("IssueInstant", "2020-01-01T00:00:00Z");

    assertRejected("Multiple assertions found in the SAML document", doc);
  }

  @Test
  void encryptedAssertion_isRejected() throws Exception {
    Document doc = signedResponse();
    response(doc).appendChild(doc.createElementNS(SAML, "saml2:EncryptedAssertion"));

    assertRejected("Encrypted assertions are not allowed", doc);
  }

  @Test
  void sha1Signature_isRejected() throws Exception {
    Document doc = signedResponse();
    first(doc, DSIG, "SignatureMethod")
        .setAttribute("Algorithm", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1);

    assertRejected("Unsupported SignatureMethod algorithm", doc);
  }

  @Test
  void replayedAssertionWithRefreshedResponse_isRejected() throws Exception {
    Document doc = unsignedResponse();
    set(doc, SAML, "Assertion", "IssueInstant", Instant.now().minusSeconds(120).toString());

    assertRejected("Assertion IssueInstant out of the allowed interval", sign(doc));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidContents")
  void signedResponseWithInvalidContent_isRejected(String reason, Consumer<Document> change)
      throws Exception {
    Document doc = unsignedResponse();
    change.accept(doc);

    assertRejected(reason, sign(doc));
  }

  static Stream<Arguments> invalidContents() {
    String past = Instant.now().minus(1, ChronoUnit.HOURS).toString();
    String future = Instant.now().plus(1, ChronoUnit.HOURS).toString();
    return Stream.of(
        attack(
            "Response Destination mismatch",
            doc -> set(doc, SAMLP, "Response", "Destination", "https://other.test/saml/acs")),
        attack(
            "Response Issuer mismatch",
            doc -> first(doc, SAML, "Issuer").setTextContent("https://other.test")),
        attack(
            "Response is not successful",
            doc ->
                set(
                    doc,
                    SAMLP,
                    "StatusCode",
                    "Value",
                    "urn:oasis:names:tc:SAML:2.0:status:Responder")),
        attack(
            "Invalid assertion version", doc -> set(doc, SAML, "Assertion", "Version", "1.1")),
        attack(
            "Missing or invalid IssueInstant in Assertion",
            doc -> assertion(doc).removeAttribute("IssueInstant")),
        attack(
            "Assertion Issuer mismatch",
            doc ->
                ((Element) assertion(doc).getElementsByTagNameNS(SAML, "Issuer").item(0))
                    .setTextContent("https://other.test")),
        attack(
            "Invalid SubjectConfirmation method",
            doc ->
                set(
                    doc,
                    SAML,
                    "SubjectConfirmation",
                    "Method",
                    "urn:oasis:names:tc:SAML:2.0:cm:sender-vouches")),
        attack(
            "Assertion Recipient mismatch",
            doc ->
                set(
                    doc,
                    SAML,
                    "SubjectConfirmationData",
                    "Recipient",
                    "https://other.test/saml/acs")),
        attack(
            "Assertion has expired",
            doc -> set(doc, SAML, "SubjectConfirmationData", "NotOnOrAfter", past)),
        attack(
            "Assertion has expired", doc -> set(doc, SAML, "Conditions", "NotOnOrAfter", past)),
        attack(
            "Assertion not yet valid", doc -> set(doc, SAML, "Conditions", "NotBefore", future)),
        attack(
            "Assertion Audience mismatch",
            doc -> first(doc, SAML, "Audience").setTextContent("https://other.test")),
        attack(
            "Expected exactly one Audience in AudienceRestriction",
            doc -> {
              Element audience = first(doc, SAML, "Audience");
              audience.getParentNode().appendChild(audience.cloneNode(true));
            }),
        attack(
            "Expected exactly one Conditions in Assertion",
            doc -> assertion(doc).removeChild(first(doc, SAML, "Conditions"))),
        attack(
            "Missing AuthnStatement",
            doc -> assertion(doc).removeChild(first(doc, SAML, "AuthnStatement"))));
  }

  private void assertRejected(String reason, Document doc) {
    assertEquals(
        reason, assertThrows(SamlSignatureException.class, () -> validate(doc)).getMessage());
  }

  private static void set(
      Document doc, String namespace, String element, String attribute, String value) {
    first(doc, namespace, element).setAttribute(attribute, value);
  }

  static Stream<Arguments> wrappingAttacks() {
    return Stream.of(
        attack(
            "unsigned NameID before the signed assertion",
            doc -> {
              Element subject = doc.createElementNS(SAML, "saml2:Subject");
              subject.appendChild(nameId(doc, FORGED_USER));
              response(doc).insertBefore(subject, assertion(doc));
            }),
        attack(
            "forged assertion before the signed one",
            doc -> response(doc).insertBefore(forgedAssertion(doc, "_forged"), assertion(doc))),
        attack(
            "forged assertion after the signed one",
            doc -> response(doc).appendChild(forgedAssertion(doc, "_forged"))),
        attack(
            "forged assertion reusing the signed ID",
            doc -> response(doc).insertBefore(forgedAssertion(doc, "_assertion"), assertion(doc))),
        attack(
            "signed assertion nested in the forged one",
            doc -> {
              Element signed = assertion(doc);
              Element forged = forgedAssertion(doc, "_forged");
              response(doc).replaceChild(forged, signed);
              forged.appendChild(signed);
            }),
        attack(
            "signature moved to the forged assertion, signed one inside ds:Object",
            doc -> {
              Element signed = assertion(doc);
              Element signature = first(doc, DSIG, "Signature");
              Element forged = forgedAssertion(doc, "_forged");
              response(doc).replaceChild(forged, signed);
              forged.appendChild(signature);
              Element object = doc.createElementNS(DSIG, "ds:Object");
              object.appendChild(signed);
              signature.appendChild(object);
            }),
        attack(
            "signed assertion moved to Extensions, forged one in its place",
            doc -> {
              Element signed = assertion(doc);
              response(doc).replaceChild(forgedAssertion(doc, "_forged"), signed);
              Element extensions = doc.createElementNS(SAMLP, "saml2p:Extensions");
              extensions.appendChild(signed);
              response(doc).insertBefore(extensions, response(doc).getFirstChild());
            }),
        attack(
            "signed response wrapped in a forged root response",
            doc -> {
              Element original = response(doc);
              Element forgedRoot = (Element) original.cloneNode(false);
              doc.replaceChild(forgedRoot, original);
              forgedRoot.appendChild(original);
            }),
        attack(
            "signature moved outside the assertion",
            doc -> response(doc).appendChild(first(doc, DSIG, "Signature"))),
        attack(
            "NameID changed after signing",
            doc -> first(doc, SAML, "NameID").setTextContent(FORGED_USER)));
  }

  private static Arguments attack(String description, Consumer<Document> attack) {
    return Arguments.of(description, attack);
  }

  private Map<String, String> validate(Document doc) throws Exception {
    return samlValidator
        .validateSamlResponseAsync(
            SamlTestIdp.encode(SamlTestIdp.serialize(doc)),
            idp.certificate(),
            INTERVAL_SECONDS,
            new SamlExpectedValues(
                SamlTestIdp.IDP_ENTITY_ID, SamlTestIdp.SP_ENTITY_ID, SamlTestIdp.ACS_URL))
        .await()
        .indefinitely();
  }

  private Document signedResponse() throws Exception {
    return sign(unsignedResponse());
  }

  private Document unsignedResponse() throws Exception {
    return idp.unsignedResponse(SIGNED_USER);
  }

  private static Document sign(Document doc) throws Exception {
    return idp.sign(doc);
  }

  private static Element forgedAssertion(Document doc, String id) {
    Element assertion = doc.createElementNS(SAML, "saml2:Assertion");
    assertion.setAttribute("ID", id);
    assertion.setAttribute("Version", "2.0");
    Element subject = doc.createElementNS(SAML, "saml2:Subject");
    subject.appendChild(nameId(doc, FORGED_USER));
    assertion.appendChild(subject);
    return assertion;
  }

  private static Element nameId(Document doc, String value) {
    Element nameId = doc.createElementNS(SAML, "saml2:NameID");
    nameId.setTextContent(value);
    return nameId;
  }

  private static Element response(Document doc) {
    return doc.getDocumentElement();
  }

  private static Element assertion(Document doc) {
    return first(doc, SAML, "Assertion");
  }

  private static Element first(Document doc, String namespace, String localName) {
    Node node = doc.getElementsByTagNameNS(namespace, localName).item(0);
    return (Element) node;
  }
}
