package it.pagopa.selfcare.auth.util;

import static it.pagopa.selfcare.auth.util.SamlValidator.SAML_ASSERTION_NS;
import static it.pagopa.selfcare.auth.util.SamlValidator.SAML_PROTOCOL_NS;
import static it.pagopa.selfcare.auth.util.SamlValidator.children;

import it.pagopa.selfcare.auth.exception.SamlSignatureException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.w3c.dom.Element;

/**
 * Validates the content of a SAML response whose assertion signature has already been verified.
 *
 * <p>Aligned with the OneIdentity checks, except for the SPID/CIE specific ones. The IdP is Google
 * Workspace and the login is IdP-initiated: there is no AuthnRequest to match (InResponseTo,
 * requested level and attributes), the NameID is not transient and only the assertion is signed.
 */
@Slf4j
final class SamlAssertionValidator {

  private static final String ISSUER = "Issuer";
  private static final String SAML_VERSION = "2.0";
  private static final String STATUS_SUCCESS = "urn:oasis:names:tc:SAML:2.0:status:Success";
  private static final String METHOD_BEARER = "urn:oasis:names:tc:SAML:2.0:cm:bearer";

  private final SamlExpectedValues expected;
  private final Duration tolerance;
  private final Instant now;

  SamlAssertionValidator(SamlExpectedValues expected, Duration tolerance, Instant now) {
    this.expected = expected;
    this.tolerance = tolerance;
    this.now = now;
  }

  void validate(Element assertion) {
    validateResponse((Element) assertion.getParentNode());

    require(SAML_VERSION.equals(assertion.getAttribute("Version")), "Invalid assertion version");
    validateIssueInstant(assertion);
    requireSignedValue(
        ISSUER, expected.idpEntityId(), text(single(assertion, SAML_ASSERTION_NS, ISSUER)));
    validateSubjectConfirmation(single(assertion, SAML_ASSERTION_NS, "Subject"));
    validateConditions(single(assertion, SAML_ASSERTION_NS, "Conditions"));
    validateAuthnStatement(assertion);
  }

  /** The response is not signed: its values must never be logged. */
  private void validateResponse(Element response) {
    require(!response.getAttribute("ID").isBlank(), "Response has no ID");
    require(SAML_VERSION.equals(response.getAttribute("Version")), "Invalid response version");
    require(
        expected.acsUrl().equals(response.getAttribute("Destination")),
        "Response Destination mismatch");
    require(
        expected.idpEntityId().equals(text(single(response, SAML_ASSERTION_NS, ISSUER))),
        "Response Issuer mismatch");
    Element statusCode =
        single(single(response, SAML_PROTOCOL_NS, "Status"), SAML_PROTOCOL_NS, "StatusCode");
    require(STATUS_SUCCESS.equals(statusCode.getAttribute("Value")), "Response is not successful");
  }

  private void validateIssueInstant(Element assertion) {
    Duration age = Duration.between(instant(assertion, "IssueInstant"), now).abs();
    require(age.compareTo(tolerance) <= 0, "Assertion IssueInstant out of the allowed interval");
  }

  private void validateSubjectConfirmation(Element subject) {
    Element confirmation = single(subject, SAML_ASSERTION_NS, "SubjectConfirmation");
    require(
        METHOD_BEARER.equals(confirmation.getAttribute("Method")),
        "Invalid SubjectConfirmation method");

    Element data = single(confirmation, SAML_ASSERTION_NS, "SubjectConfirmationData");
    requireSignedValue("Recipient", expected.acsUrl(), data.getAttribute("Recipient"));
    validateNotOnOrAfter(data);
  }

  private void validateConditions(Element conditions) {
    require(
        now.plus(tolerance).isAfter(instant(conditions, "NotBefore")), "Assertion not yet valid");
    validateNotOnOrAfter(conditions);

    Element restriction = single(conditions, SAML_ASSERTION_NS, "AudienceRestriction");
    requireSignedValue(
        "Audience",
        expected.spEntityId(),
        text(single(restriction, SAML_ASSERTION_NS, "Audience")));
  }

  private void validateAuthnStatement(Element assertion) {
    List<Element> statements = children(assertion, SAML_ASSERTION_NS, "AuthnStatement");
    require(!statements.isEmpty(), "Missing AuthnStatement");
    Element context = single(statements.get(0), SAML_ASSERTION_NS, "AuthnContext");
    require(
        !text(single(context, SAML_ASSERTION_NS, "AuthnContextClassRef")).isEmpty(),
        "Empty AuthnContextClassRef");
  }

  private void validateNotOnOrAfter(Element element) {
    require(
        now.minus(tolerance).isBefore(instant(element, "NotOnOrAfter")), "Assertion has expired");
  }

  private static Element single(Element parent, String namespace, String localName) {
    List<Element> elements = children(parent, namespace, localName);
    require(
        elements.size() == 1, "Expected exactly one " + localName + " in " + parent.getLocalName());
    return elements.get(0);
  }

  private static Instant instant(Element element, String attribute) {
    try {
      return Instant.parse(element.getAttribute(attribute));
    } catch (DateTimeParseException e) {
      throw new SamlSignatureException(
          "Missing or invalid " + attribute + " in " + element.getLocalName());
    }
  }

  private static String text(Element element) {
    return element.getTextContent().strip();
  }

  /** The actual value is signed by the IdP, so it is safe to log it to spot misconfigurations. */
  private static void requireSignedValue(String name, String expectedValue, String actualValue) {
    if (!expectedValue.equals(actualValue)) {
      log.warn(
          "event=saml_assertion_mismatch field={} expected={} actual={}",
          name,
          expectedValue,
          actualValue);
      throw new SamlSignatureException("Assertion " + name + " mismatch");
    }
  }

  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new SamlSignatureException(message);
    }
  }
}
