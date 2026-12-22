package it.pagopa.selfcare.auth.util;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import it.pagopa.selfcare.auth.exception.SamlSignatureException;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.xml.security.algorithms.MessageDigestAlgorithm;
import org.apache.xml.security.signature.SignedInfo;
import org.apache.xml.security.signature.XMLSignature;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

@Slf4j
@ApplicationScoped
public class SamlValidator {

  public static final String INTERNAL_ID = "internal_id";

  static final String SAML_ASSERTION_NS = "urn:oasis:names:tc:SAML:2.0:assertion";
  static final String SAML_PROTOCOL_NS = "urn:oasis:names:tc:SAML:2.0:protocol";
  private static final String XML_DSIG_NS = "http://www.w3.org/2000/09/xmldsig#";

  private static final Set<String> ALLOWED_SIGNATURE_METHODS =
      Set.of(
          XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA256,
          XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA384,
          XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA512);
  private static final Set<String> ALLOWED_DIGEST_METHODS =
      Set.of(
          MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA256,
          MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA384,
          MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA512);

  /** Checks certificate, signature and timestamp only, not the content of the assertion. */
  public boolean validateSamlResponse(String samlResponse, String idpCert, long interval)
      throws Exception {
    return createValidationPipeline(interval, fromBase64(idpCert)).apply(samlResponse);
  }

  public Uni<Map<String, String>> validateSamlResponseAsync(
      String samlResponse, String idpCert, long interval, SamlExpectedValues expectedValues) {
    return createAsyncValidationPipeline(interval, fromBase64(idpCert), expectedValues)
        .apply(samlResponse)
        .onItem()
        .invoke(result -> log.info("event=saml_validation_completed attributes={}", result.size()));
  }

  private Function<String, Boolean> createValidationPipeline(long interval, String idpCertContent)
      throws Exception {
    return samlResponse ->
        Optional.of(samlResponse)
            .map(this::decodeSamlResponse)
            .map(this::cleanXmlContent)
            .map(this::parseXmlDocumentSafe)
            .filter(doc -> isTimestampValid(doc, interval))
            .map(doc -> createCertificateDocument(doc, idpCertContent))
            .map(
                certDoc -> {
                  try {
                    return validateCertificateSafe(certDoc);
                  } catch (Exception e) {
                    throw new SamlSignatureException("Certificate validation failed");
                  }
                })
            .map(this::validateSignatureSafe)
            .map(Objects::nonNull)
            .orElseThrow(() -> new SamlSignatureException("SAML validation failed"));
  }

  private Function<String, Uni<Map<String, String>>> createAsyncValidationPipeline(
      long interval, String idpCertContent, SamlExpectedValues expectedValues) {
    return samlResponse ->
        Uni.createFrom()
            .item(samlResponse)
            .onItem()
            .transform(this::decodeSamlResponse)
            .onItem()
            .transform(this::cleanXmlContent)
            .onItem()
            .transformToUni(this::parseXmlDocumentAsync)
            .onItem()
            .invoke(this::validateStructure)
            .onItem()
            .transformToUni(doc -> validateTimestampAsync(doc, interval))
            .onItem()
            .transformToUni(doc -> extractCertificateAsync(doc, idpCertContent))
            .onItem()
            .invoke(assertion -> validateAssertion(assertion, interval, expectedValues))
            .onItem()
            .transform(this::extractSamlInfo)
            .onItem()
            .transformToUni(attributes -> Uni.createFrom().item(attributes))
            .onFailure()
            .transform(this::mapToSamlException);
  }

  // ==================== OPERATIONS ====================

  private String decodeSamlResponse(String samlResponse) {
    return Optional.ofNullable(samlResponse)
        .map(response -> response.getBytes(StandardCharsets.UTF_8))
        .map(Base64.getDecoder()::decode)
        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
        .orElseThrow(() -> new IllegalArgumentException("Invalid SAML response"));
  }

  public String cleanXmlContent(String xml) {
    return Optional.ofNullable(xml)
        .filter(Predicate.not(String::isEmpty))
        .map(this::removeBom)
        .map(String::trim)
        .map(this::decodeBase64IfNeeded)
        .map(this::removeControlCharacters)
        .orElseThrow(() -> new IllegalArgumentException("XML content is null or empty"));
  }

  private String removeBom(String xml) {
    return xml.startsWith("\uFEFF") ? xml.substring(1) : xml;
  }

  private String decodeBase64IfNeeded(String xml) {
    return (!xml.startsWith("<?xml") && !xml.startsWith("<")) ? tryDecodeBase64(xml) : xml;
  }

  private String tryDecodeBase64(String xml) {
    try {
      byte[] decoded = Base64.getDecoder().decode(xml);
      return new String(decoded, StandardCharsets.UTF_8).trim();
    } catch (IllegalArgumentException e) {
      log.warn("Content is not valid Base64, using original content");
      return xml;
    }
  }

  private String removeControlCharacters(String xml) {
    return xml.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]", "");
  }

  public Document parseXmlDocument(String xml) throws Exception {
    DocumentBuilderFactory factory = createSecureDocumentBuilderFactory();
    DocumentBuilder builder = factory.newDocumentBuilder();

    ByteArrayInputStream bis = new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8));
    InputSource inputSource = new InputSource(bis);
    inputSource.setEncoding("UTF-8");

    return builder.parse(inputSource);
  }

  private DocumentBuilderFactory createSecureDocumentBuilderFactory() throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    factory.setValidating(false);
    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory;
  }

  private Document parseXmlDocumentSafe(String xml) {
    try {
      return parseXmlDocument(xml);
    } catch (Exception e) {
      throw new SamlSignatureException("Failed to parse XML document");
    }
  }

  private Uni<Document> parseXmlDocumentAsync(String xml) {
    return Uni.createFrom()
        .item(() -> parseXmlDocumentSafe(xml))
        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
  }

  public boolean isTimestampValid(Document doc, long maxSeconds) {
    return extractTimestamp(doc)
        .map(this::parseInstant)
        .map(issueInstant -> validateTimestampDifference(issueInstant, maxSeconds))
        .orElse(false);
  }

  private Optional<String> extractTimestamp(Document doc) {
    NodeList responseNodeList =
        doc.getElementsByTagNameNS("urn:oasis:names:tc:SAML:2.0:protocol", "Response");

    return (responseNodeList.getLength() > 0)
        ? Optional.of(((Element) responseNodeList.item(0)).getAttribute("IssueInstant"))
            .filter(Predicate.not(String::isBlank))
        : Optional.empty();
  }

  private Instant parseInstant(String issueInstantString) {
    try {
      return Instant.parse(issueInstantString);
    } catch (Exception e) {
      log.error("Failed to parse timestamp");
      throw new SamlSignatureException("Invalid timestamp format");
    }
  }

  private boolean validateTimestampDifference(Instant issueInstant, long maxSeconds) {
    Instant now = Instant.now();
    Duration timeDifference = Duration.between(issueInstant, now);

    log.info(
        "Response timestamp: {}. Current time: {}. Difference: {} seconds.",
        issueInstant,
        now,
        timeDifference.toSeconds());

    return Math.abs(timeDifference.toSeconds()) <= maxSeconds;
  }

  private Uni<Document> validateTimestampAsync(Document doc, long interval) {
    return isTimestampValid(doc, interval)
        ? Uni.createFrom().item(doc)
        : Uni.createFrom()
            .failure(
                new SamlSignatureException(
                    "Response timestamp is too old. Possible replay attack."));
  }

  private CertificateDocument createCertificateDocument(Document doc, String idpCertContent) {
    try {
      X509Certificate certificate = extractCertificateFromSaml(doc, idpCertContent);
      return new CertificateDocument(certificate, doc);
    } catch (Exception e) {
      throw new SamlSignatureException("Failed to extract certificate");
    }
  }

  private X509Certificate extractCertificateFromSaml(Document doc, String idpCert)
      throws Exception {
    String certContent = extractCertificateContent(doc);
    validateCertificateContent(certContent, idpCert);
    return createCertificateFromContent(certContent);
  }

  private String extractCertificateContent(Document doc) {
    NodeList certNodes =
        doc.getElementsByTagNameNS("http://www.w3.org/2000/09/xmldsig#", "X509Certificate");

    return Optional.of(certNodes)
        .filter(nodes -> nodes.getLength() > 0)
        .map(nodes -> nodes.item(0).getTextContent().trim())
        .map(content -> content.replaceAll("\\s", ""))
        .orElseThrow(
            () -> new SecurityException("No X.509 certificate found in the SAML response"));
  }

  private void validateCertificateContent(String certContent, String idpCert) {
    Optional.of(certContent)
        .filter(content -> content.equals(idpCert))
        .orElseThrow(() -> new SecurityException("Incorrect certificate"));
  }

  private X509Certificate createCertificateFromContent(String certContent) throws Exception {
    byte[] certBytes = Base64.getDecoder().decode(certContent);
    CertificateFactory factory = CertificateFactory.getInstance("X.509");
    ByteArrayInputStream bis = new ByteArrayInputStream(certBytes);
    return (X509Certificate) factory.generateCertificate(bis);
  }

  @SneakyThrows
  private Uni<Element> extractCertificateAsync(Document doc, String idpCertContent) {
    return Uni.createFrom()
        .item(() -> createCertificateDocument(doc, idpCertContent))
        .onItem()
        .transformToUni(this::validateCertificateAsync)
        .onItem()
        .transformToUni(this::validateSignatureAsync)
        .runSubscriptionOn(Infrastructure.getDefaultWorkerPool());
  }

  public void validateCertificate(X509Certificate certificate) throws Exception {
    try {
      certificate.checkValidity();
      log.info("Certificate is valid - valid until: {}", certificate.getNotAfter());
    } catch (CertificateExpiredException e) {
      throw new SecurityException("Certificate expired on: " + certificate.getNotAfter(), e);
    } catch (CertificateNotYetValidException e) {
      throw new SecurityException(
          "Certificate not yet valid until: " + certificate.getNotBefore(), e);
    }
  }

  private CertificateDocument validateCertificateSafe(CertificateDocument certDoc) {
    try {
      validateCertificate(certDoc.certificate());
    } catch (Exception e) {
      log.error(
          "event=saml_certificate_invalid reason={} message={}",
          e.getClass().getSimpleName(),
          e.getMessage());
      throw new SamlSignatureException("Certificate validation failed");
    }
    return certDoc;
  }

  private Uni<CertificateDocument> validateCertificateAsync(CertificateDocument certDoc) {
    return Uni.createFrom().item(() -> validateCertificateSafe(certDoc));
  }

  boolean validateSignature(Document doc, PublicKey publicKey) throws Exception {
    return verifySignedAssertion(doc, publicKey) != null;
  }

  /** Rejects wrapped or ambiguous documents before looking at any of their values. */
  private void validateStructure(Document doc) {
    try {
      extractSignatureElement(doc, extractAssertion(doc));
    } catch (SamlSignatureException e) {
      log.warn("event=saml_signature_rejected reason=\"{}\"", e.getMessage());
      throw e;
    }
  }

  private void validateAssertion(
      Element assertion, long interval, SamlExpectedValues expectedValues) {
    try {
      new SamlAssertionValidator(expectedValues, Duration.ofSeconds(interval), Instant.now())
          .validate(assertion);
    } catch (SamlSignatureException e) {
      log.warn("event=saml_assertion_rejected reason=\"{}\"", e.getMessage());
      throw e;
    }
  }

  /**
   * Verifies the signature and returns the assertion it covers. User data must be read only from
   * the returned element: anything else in the document is attacker-controlled (XML Signature
   * Wrapping).
   */
  private Element verifySignedAssertion(Document doc, PublicKey publicKey) throws Exception {
    Element assertion = extractAssertion(doc);
    Element signatureElement = extractSignatureElement(doc, assertion);

    validateXmlSignature(signatureElement, assertion, publicKey);
    return assertion;
  }

  /** Counts the elements at any depth, so that nested ones are rejected too. */
  private Element extractAssertion(Document doc) {
    if (doc.getElementsByTagNameNS(SAML_PROTOCOL_NS, "Response").getLength() > 1) {
      throw new SamlSignatureException("Multiple responses found in the SAML document");
    }
    if (doc.getElementsByTagNameNS(SAML_ASSERTION_NS, "EncryptedAssertion").getLength() > 0) {
      throw new SamlSignatureException("Encrypted assertions are not allowed");
    }

    NodeList assertions = doc.getElementsByTagNameNS(SAML_ASSERTION_NS, "Assertion");
    if (assertions.getLength() == 0) {
      throw new SamlSignatureException("No <saml2:Assertion> element found in the document.");
    }
    if (assertions.getLength() > 1) {
      throw new SamlSignatureException("Multiple assertions found in the SAML document");
    }

    Element response = doc.getDocumentElement();
    Element assertion = (Element) assertions.item(0);
    if (!isElement(response, SAML_PROTOCOL_NS, "Response")
        || assertion.getParentNode() != response) {
      throw new SamlSignatureException("Assertion is not a direct child of the SAML response");
    }
    if (assertion.getAttribute("ID").isBlank()) {
      throw new SamlSignatureException("Assertion has no ID");
    }
    if (doc.getElementsByTagNameNS(SAML_ASSERTION_NS, "NameID").getLength()
        != assertion.getElementsByTagNameNS(SAML_ASSERTION_NS, "NameID").getLength()) {
      throw new SamlSignatureException("NameID found outside the assertion");
    }

    assertion.setIdAttribute("ID", true);
    return assertion;
  }

  private Element extractSignatureElement(Document doc, Element assertion) {
    NodeList signatures = doc.getElementsByTagNameNS(XML_DSIG_NS, "Signature");
    if (signatures.getLength() == 0) {
      throw new SamlSignatureException("No digital signature found in the SAML document");
    }
    if (signatures.getLength() > 1) {
      throw new SamlSignatureException("Multiple digital signatures found in the SAML document");
    }

    Element signature = (Element) signatures.item(0);
    if (signature.getParentNode() != assertion) {
      throw new SamlSignatureException("Digital signature is not a direct child of the assertion");
    }
    requireAllowedAlgorithm(signature, "SignatureMethod", ALLOWED_SIGNATURE_METHODS);
    requireAllowedAlgorithm(signature, "DigestMethod", ALLOWED_DIGEST_METHODS);
    return signature;
  }

  private void requireAllowedAlgorithm(Element signature, String localName, Set<String> allowed) {
    NodeList methods = signature.getElementsByTagNameNS(XML_DSIG_NS, localName);
    boolean allAllowed =
        IntStream.range(0, methods.getLength())
            .mapToObj(i -> ((Element) methods.item(i)).getAttribute("Algorithm"))
            .allMatch(allowed::contains);
    if (!allAllowed) {
      throw new SamlSignatureException("Unsupported " + localName + " algorithm");
    }
  }

  private void validateXmlSignature(
      Element signatureElement, Element assertion, PublicKey publicKey) throws Exception {
    initializeXmlSecurity();

    XMLSignature signature = new XMLSignature(signatureElement, "");
    if (!signature.checkSignatureValue(publicKey)) {
      throw new SamlSignatureException("Digital signature is not valid");
    }

    SignedInfo signedInfo = signature.getSignedInfo();
    if (signedInfo.getLength() != 1
        || !("#" + assertion.getAttribute("ID")).equals(signedInfo.item(0).getURI())
        || signedInfo.item(0).getContentsBeforeTransformation().getSubNode() != assertion) {
      throw new SamlSignatureException("Digital signature does not cover the assertion");
    }
    log.info("Digital signature validated successfully");
  }

  private void initializeXmlSecurity() {
    Optional.of(org.apache.xml.security.Init.isInitialized())
        .filter(initialized -> !initialized)
        .ifPresent(unused -> org.apache.xml.security.Init.init());
  }

  private Element validateSignatureSafe(CertificateDocument certDoc) {
    try {
      return verifySignedAssertion(certDoc.document(), certDoc.certificate().getPublicKey());
    } catch (Exception e) {
      // Only our own messages are logged: library ones may contain attacker-controlled values
      log.warn(
          "event=saml_signature_rejected reason=\"{}\"",
          e instanceof SamlSignatureException ? e.getMessage() : e.getClass().getSimpleName());
      throw new SamlSignatureException("Signature validation failed");
    }
  }

  private Uni<Element> validateSignatureAsync(CertificateDocument certDoc) {
    return Uni.createFrom().item(() -> validateSignatureSafe(certDoc));
  }

  Map<String, String> extractSamlInfo(Element signedAssertion) {
    return Map.of(INTERNAL_ID, extractNameId(signedAssertion));
  }

  private String extractNameId(Element signedAssertion) {
    List<Element> nameIds =
        children(signedAssertion, SAML_ASSERTION_NS, "Subject").stream()
            .flatMap(subject -> children(subject, SAML_ASSERTION_NS, "NameID").stream())
            .toList();
    if (nameIds.size() != 1 || nameIds.get(0).getTextContent().isBlank()) {
      throw new SamlSignatureException("The signed assertion must contain exactly one NameID");
    }
    return nameIds.get(0).getTextContent();
  }

  static List<Element> children(Element parent, String namespace, String localName) {
    NodeList nodes = parent.getChildNodes();
    return IntStream.range(0, nodes.getLength())
        .mapToObj(nodes::item)
        .filter(node -> isElement(node, namespace, localName))
        .map(Element.class::cast)
        .toList();
  }

  private static boolean isElement(Node node, String namespace, String localName) {
    return node instanceof Element
        && namespace.equals(node.getNamespaceURI())
        && localName.equals(node.getLocalName());
  }

  public Optional<String> extractIssuer(Document doc) {
    return extractTextContent(doc, "urn:oasis:names:tc:SAML:2.0:assertion", "Issuer");
  }

  public Optional<String> extractSessionIndex(Document doc) {
    NodeList authnNodes =
        doc.getElementsByTagNameNS("urn:oasis:names:tc:SAML:2.0:assertion", "AuthnStatement");

    return (authnNodes.getLength() > 0)
        ? Optional.of(((Element) authnNodes.item(0)).getAttribute("SessionIndex"))
            .filter(Predicate.not(String::isEmpty))
        : Optional.empty();
  }

  public Optional<String> extractTextContent(Document doc, String namespaceUri, String localName) {
    NodeList nodes = doc.getElementsByTagNameNS(namespaceUri, localName);
    return (nodes.getLength() > 0) ? Optional.of(nodes.item(0).getTextContent()) : Optional.empty();
  }

  public Map<String, String> extractAttributes(Document doc) {
    NodeList attributeStatements =
        doc.getElementsByTagNameNS("urn:oasis:names:tc:SAML:2.0:assertion", "AttributeStatement");

    Map<String, String> attributes = new HashMap<>();

    for (int i = 0; i < attributeStatements.getLength(); i++) {
      processAttributeStatement(attributeStatements.item(i), attributes);
    }

    return attributes;
  }

  public void processAttributeStatement(Node attributeStatement, Map<String, String> attributes) {
    NodeList children = attributeStatement.getChildNodes();

    for (int i = 0; i < children.getLength(); i++) {
      Node attribute = children.item(i);
      if (attribute.getNodeType() == Node.ELEMENT_NODE) {
        extractAttributeNameAndValue(attribute)
            .ifPresent(entry -> attributes.put(entry.getKey(), entry.getValue()));
      }
    }
  }

  public Optional<Map.Entry<String, String>> extractAttributeNameAndValue(Node attribute) {
    return extractAttributeName(attribute)
        .flatMap(name -> extractAttributeValue(attribute).map(value -> Map.entry(name, value)));
  }

  public Optional<String> extractAttributeName(Node attribute) {
    return Optional.ofNullable(attribute.getAttributes())
        .map(attrs -> attrs.getNamedItem("Name"))
        .map(Node::getTextContent);
  }

  public Optional<String> extractAttributeValue(Node attribute) {
    NodeList valueNodes = attribute.getChildNodes();
    StringBuilder value = new StringBuilder();

    for (int i = 0; i < valueNodes.getLength(); i++) {
      if (valueNodes.item(i).getNodeType() == Node.ELEMENT_NODE) {
        if (value.length() > 0) {
          value.append(",");
        }
        value.append(valueNodes.item(i).getTextContent());
      }
    }

    return value.length() > 0 ? Optional.of(value.toString()) : Optional.empty();
  }

  public String fromBase64(String publicCert) {
    return Optional.ofNullable(publicCert)
        .map(Base64.getDecoder()::decode)
        .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
        .map(this::extractCertificateContent)
        .orElseThrow(() -> new IllegalArgumentException("Invalid certificate"));
  }

  private String extractCertificateContent(String cert) {
    return cert.replace("-----BEGIN CERTIFICATE-----", "")
        .replace("-----END CERTIFICATE-----", "")
        .replaceAll("\\s", "");
  }

  // ==================== TYPED SAFE METHODS ====================

  // ==================== UTILITY METHODS ====================

  private RuntimeException mapToSamlException(Throwable throwable) {
    if (throwable instanceof SamlSignatureException) {
      return (SamlSignatureException) throwable;
    } else if (throwable instanceof RuntimeException) {
      return (RuntimeException) throwable;
    } else {
      return new SamlSignatureException("SAML validation failed");
    }
  }

  // ==================== RECORDS & SEALED CLASSES ====================

  public record CertificateDocument(X509Certificate certificate, Document document) {}
}
