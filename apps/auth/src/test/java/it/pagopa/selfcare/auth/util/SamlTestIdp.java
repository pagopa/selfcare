package it.pagopa.selfcare.auth.util;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.apache.xml.security.Init;
import org.apache.xml.security.signature.XMLSignature;
import org.apache.xml.security.transforms.Transforms;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Simulated IdP issuing SAML responses shaped like the Google Workspace ones. Keys are generated at
 * runtime, so no private key has to be committed.
 */
public final class SamlTestIdp {

  public static final String IDP_ENTITY_ID = "https://idp.test";
  public static final String SP_ENTITY_ID = "https://sp.test";
  public static final String ACS_URL = "https://sp.test/saml/acs";

  private static final String SAML = "urn:oasis:names:tc:SAML:2.0:assertion";
  private static final String SAMLP = "urn:oasis:names:tc:SAML:2.0:protocol";

  private final PrivateKey privateKey;
  private final String certificate;

  /**
   * @param privateKey base64 PKCS#8 key
   * @param certificate base64 of the PEM certificate, the same format as {@code saml.idp.cert}
   */
  public SamlTestIdp(String privateKey, String certificate) throws Exception {
    this.privateKey =
        KeyFactory.getInstance("RSA")
            .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKey)));
    this.certificate = certificate;
    Init.init();
  }

  public static SamlTestIdp create() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    KeyPair keyPair = generator.generateKeyPair();

    Instant now = Instant.now();
    X500Name name = new X500Name("CN=idp.test");
    byte[] encoded =
        new JcaX509CertificateConverter()
            .getCertificate(
                new JcaX509v3CertificateBuilder(
                        name,
                        BigInteger.ONE,
                        Date.from(now.minus(1, ChronoUnit.DAYS)),
                        Date.from(now.plus(1, ChronoUnit.DAYS)),
                        name,
                        keyPair.getPublic())
                    .build(new JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.getPrivate())))
            .getEncoded();
    String pem =
        "-----BEGIN CERTIFICATE-----"
            + Base64.getEncoder().encodeToString(encoded)
            + "-----END CERTIFICATE-----";
    return new SamlTestIdp(
        Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()), encode(pem));
  }

  public String privateKey() {
    return Base64.getEncoder().encodeToString(privateKey.getEncoded());
  }

  public String certificate() {
    return certificate;
  }

  /** The XML a user receives from the IdP after a successful login. */
  public String login(String user) throws Exception {
    return serialize(sign(unsignedResponse(user)));
  }

  Document unsignedResponse(String user) throws Exception {
    Instant now = Instant.now();
    return new SamlValidator()
        .parseXmlDocument(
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
                .formatted(
                    SAMLP,
                    SAML,
                    now,
                    now.plus(5, ChronoUnit.MINUTES),
                    IDP_ENTITY_ID,
                    SP_ENTITY_ID,
                    ACS_URL,
                    user));
  }

  Document sign(Document doc) throws Exception {
    Element assertion = (Element) doc.getElementsByTagNameNS(SAML, "Assertion").item(0);
    assertion.setIdAttribute("ID", true);
    XMLSignature signature = new XMLSignature(doc, null, XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA256);
    assertion.insertBefore(
        signature.getElement(), doc.getElementsByTagNameNS(SAML, "Subject").item(0));
    Transforms transforms = new Transforms(doc);
    transforms.addTransform(Transforms.TRANSFORM_ENVELOPED_SIGNATURE);
    transforms.addTransform(Transforms.TRANSFORM_C14N_EXCL_OMIT_COMMENTS);
    signature.addDocument("#_assertion", transforms, "http://www.w3.org/2001/04/xmlenc#sha256");
    signature.addKeyInfo(x509Certificate());
    signature.sign(privateKey);
    return doc;
  }

  private X509Certificate x509Certificate() throws Exception {
    String pem = new String(Base64.getDecoder().decode(certificate), StandardCharsets.UTF_8);
    byte[] encoded = Base64.getDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
    return (X509Certificate)
        CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(encoded));
  }

  static String serialize(Document doc) throws Exception {
    Transformer transformer = TransformerFactory.newInstance().newTransformer();
    transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
    StringWriter xml = new StringWriter();
    transformer.transform(new DOMSource(doc), new StreamResult(xml));
    return xml.toString();
  }

  public static String encode(String value) {
    return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
  }
}
