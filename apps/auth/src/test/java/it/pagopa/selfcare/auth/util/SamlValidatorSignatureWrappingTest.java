package it.pagopa.selfcare.auth.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import it.pagopa.selfcare.auth.exception.SamlSignatureException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.apache.xml.security.signature.XMLSignature;
import org.apache.xml.security.transforms.Transforms;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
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
  private static final String IDP = "https://idp.test";
  private static final String SP = "https://sp.test";
  private static final String ACS = "https://sp.test/saml/acs";

  private static KeyPair keyPair;
  private static X509Certificate certificate;
  private static String idpCert;

  private final SamlValidator samlValidator = new SamlValidator();

  @BeforeAll
  static void setUp() throws Exception {
    org.apache.xml.security.Init.init();
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    keyPair = generator.generateKeyPair();

    Instant now = Instant.now();
    X500Name name = new X500Name("CN=idp.test");
    certificate =
        new JcaX509CertificateConverter()
            .getCertificate(
                new JcaX509v3CertificateBuilder(
                        name,
                        BigInteger.ONE,
                        Date.from(now.minus(1, ChronoUnit.DAYS)),
                        Date.from(now.plus(1, ChronoUnit.DAYS)),
                        name,
                        keyPair.getPublic())
                    .build(
                        new JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.getPrivate())));
    String pem =
        "-----BEGIN CERTIFICATE-----"
            + Base64.getEncoder().encodeToString(certificate.getEncoded())
            + "-----END CERTIFICATE-----";
    idpCert = Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.UTF_8));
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
    Transformer transformer = TransformerFactory.newInstance().newTransformer();
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
    StringWriter xml = new StringWriter();
    transformer.transform(new DOMSource(doc), new StreamResult(xml));
    String samlResponse =
        Base64.getEncoder().encodeToString(xml.toString().getBytes(StandardCharsets.UTF_8));
    return samlValidator
        .validateSamlResponseAsync(
            samlResponse, idpCert, INTERVAL_SECONDS, new SamlExpectedValues(IDP, SP, ACS))
        .await()
        .indefinitely();
  }

  private Document signedResponse() throws Exception {
    return sign(unsignedResponse());
  }

  private Document unsignedResponse() throws Exception {
    Instant now = Instant.now();
    return samlValidator.parseXmlDocument(
        """
        <saml2p:Response xmlns:saml2p="%1$s" xmlns:saml2="%2$s" ID="_response" Version="2.0" IssueInstant="%3$s" Destination="%7$s">
          <saml2:Issuer>%5$s</saml2:Issuer>
          <saml2p:Status><saml2p:StatusCode Value="urn:oasis:names:tc:SAML:2.0:status:Success"/></saml2p:Status>
          <saml2:Assertion ID="_assertion" Version="2.0" IssueInstant="%3$s">
            <saml2:Issuer>%5$s</saml2:Issuer>
            <saml2:Subject>
              <saml2:NameID>%8$s</saml2:NameID>
              <saml2:SubjectConfirmation Method="urn:oasis:names:tc:SAML:2.0:cm:bearer">
                <saml2:SubjectConfirmationData NotOnOrAfter="%4$s" Recipient="%7$s"/>
              </saml2:SubjectConfirmation>
            </saml2:Subject>
            <saml2:Conditions NotBefore="%3$s" NotOnOrAfter="%4$s">
              <saml2:AudienceRestriction><saml2:Audience>%6$s</saml2:Audience></saml2:AudienceRestriction>
            </saml2:Conditions>
            <saml2:AuthnStatement AuthnInstant="%3$s">
              <saml2:AuthnContext><saml2:AuthnContextClassRef>urn:oasis:names:tc:SAML:2.0:ac:classes:unspecified</saml2:AuthnContextClassRef></saml2:AuthnContext>
            </saml2:AuthnStatement>
          </saml2:Assertion>
        </saml2p:Response>
        """
            .formatted(SAMLP, SAML, now, now.plus(5, ChronoUnit.MINUTES), IDP, SP, ACS, SIGNED_USER));
  }

  private static Document sign(Document doc) throws Exception {
    Element assertion = assertion(doc);
    assertion.setIdAttribute("ID", true);
    XMLSignature signature = new XMLSignature(doc, null, XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA256);
    assertion.insertBefore(signature.getElement(), first(doc, SAML, "Subject"));
    Transforms transforms = new Transforms(doc);
    transforms.addTransform(Transforms.TRANSFORM_ENVELOPED_SIGNATURE);
    transforms.addTransform(Transforms.TRANSFORM_C14N_EXCL_OMIT_COMMENTS);
    signature.addDocument("#_assertion", transforms, "http://www.w3.org/2001/04/xmlenc#sha256");
    signature.addKeyInfo(certificate);
    signature.sign(keyPair.getPrivate());
    return doc;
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
