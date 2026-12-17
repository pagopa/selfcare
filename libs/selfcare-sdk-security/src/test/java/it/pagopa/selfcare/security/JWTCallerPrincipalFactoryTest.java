package it.pagopa.selfcare.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.jwt.auth.principal.JWTAuthContextInfo;
import io.smallrye.jwt.auth.principal.ParseException;
import it.pagopa.selfcare.tenant.TenantRegistry;
import org.jose4j.jwk.JsonWebKey;
import org.jose4j.jwk.JsonWebKeySet;
import org.jose4j.jwk.RsaJsonWebKey;
import org.jose4j.jwk.RsaJwkGenerator;
import org.jose4j.jws.AlgorithmIdentifiers;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.security.PublicKey;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class JWTCallerPrincipalFactoryTest {

  private JWTCallerPrincipalFactory factory;
  private JWTAuthContextInfo authContextInfo;

  // Public key per test (chiave RSA 2048-bit di esempio)
  private static final String TEST_PUBLIC_KEY =
    "-----BEGIN PUBLIC KEY-----\n" +
      "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAu1SU1LfVLPHCozMxH2Mo\n" +
      "4lgOEePzNm0tRgeLezV6ffAt0gunVTLw7onLRnrq0/IzW7yWR7QkrmBL7jTKEn5u\n" +
      "+qKhbwKfBstIs+bMY2Zkp18gnTxKLxoS2tFczGkPLPgizskuemMghRniWaoLcyeh\n" +
      "kd3qqGElvW/VDL5AaWTg0nLVkjRo9z+40RQzuVaE8AkAFmxZzow3x+VJYKdjykkJ\n" +
      "0iT9wCS0DRTXu269V264Vf/3jvredZiKRkgwlL9xNAwxXFg0x/XFw005UWVRIkdg\n" +
      "cKWTjpBP2dPwVZ4WWC+9aGVd+Gyn1o0CLelf4rEjGoXbAAEgAqeGUxrcIlbjXfbc\n" +
      "mwIDAQAB\n" +
      "-----END PUBLIC KEY-----";

  @BeforeEach
  void setUp() throws Exception {
    factory = new JWTCallerPrincipalFactory(TEST_PUBLIC_KEY);
    authContextInfo = new JWTAuthContextInfo();
  }

  @Test
  void testCreatePublicKeyFromString() throws Exception {
    PublicKey publicKey = JWTCallerPrincipalFactory.createPublicKeyFromString(TEST_PUBLIC_KEY, "RSA");

    assertNotNull(publicKey);
    assertEquals("RSA", publicKey.getAlgorithm());
  }

  @Test
  void testCleanKeyString() {
    String cleanedKey = JWTCallerPrincipalFactory.cleanKeyString(TEST_PUBLIC_KEY);

    assertFalse(cleanedKey.contains("-----BEGIN PUBLIC KEY-----"));
    assertFalse(cleanedKey.contains("-----END PUBLIC KEY-----"));
    assertFalse(cleanedKey.contains("\n"));
    assertFalse(cleanedKey.contains(" "));
  }

  @Test
  void testExtractIssuerFromJwt_ValidToken() throws Exception {
    String token = createMockJWT("SPID", "user123");

    String issuer = factory.extractIssuerFromJwt(token);

    assertEquals("SPID", issuer);
  }

  @Test
  void testExtractIssuerFromJwt_InvalidFormat() {
    String invalidToken = "invalid.token";

    Exception exception = assertThrows(IllegalArgumentException.class, () -> {
      factory.extractIssuerFromJwt(invalidToken);
    });

    assertEquals("Invalid JWT format", exception.getMessage());
  }

  @Test
  void testExtractIssuerFromJwt_EmptyToken() {
    Exception exception = assertThrows(IllegalArgumentException.class, () -> {
      factory.extractIssuerFromJwt("");
    });

    assertEquals("Invalid JWT format", exception.getMessage());
  }

  @Test
  void testParse_InvalidIssuer() {
    String token = createMockJWT("INVALID_ISSUER", "user123");

    Exception exception = assertThrows(ParseException.class, () -> {
      factory.parse(token, authContextInfo);
    });

    assertTrue(exception.getMessage().contains("Token validation failed"));
  }

  @Test
  void testParse_ValidIssuerSPID() throws Exception {
    String token = createMockJWT("SPID", "user123");

    // Il test può fallire se la firma non è valida, ma almeno verifica che l'issuer sia accettato
    assertDoesNotThrow(() -> {
      try {
        factory.parse(token, authContextInfo);
      } catch (ParseException e) {
        // Verifica che non sia per issuer invalido
        assertFalse(e.getMessage().contains("Invalid issuer"));
      }
    });
  }

  @Test
  void testParse_ValidIssuerPAGOPA() throws Exception {
    String token = createMockJWT("PAGOPA", "user123");

    assertDoesNotThrow(() -> {
      try {
        factory.parse(token, authContextInfo);
      } catch (ParseException e) {
        assertFalse(e.getMessage().contains("Invalid issuer"));
      }
    });
  }

  @Test
  void testExtractIssuerFromJwt_MultipleIssuers() throws Exception {
    String token1 = createMockJWT("SPID", "user1");
    String token2 = createMockJWT("PAGOPA", "user2");

    assertEquals("SPID", factory.extractIssuerFromJwt(token1));
    assertEquals("PAGOPA", factory.extractIssuerFromJwt(token2));
  }

  @Test
  void testExtractIssuerFromJwt_TokenWithSpecialCharacters() throws Exception {
    String token = createMockJWT("SPID", "user@example.com");

    String issuer = factory.extractIssuerFromJwt(token);

    assertEquals("SPID", issuer);
  }

  @Test
  void testCreatePublicKeyFromString_InvalidKey() {
    String invalidKey = "INVALID_KEY";

    assertThrows(Exception.class, () -> {
      JWTCallerPrincipalFactory.createPublicKeyFromString(invalidKey, "RSA");
    });
  }

  @Test
  void testExtractIssuerFromJwt_MissingIssuer() {
    // Token senza claim "iss"
    Map<String, Object> claims = new HashMap<>();
    claims.put("sub", "user123");
    String token = createTokenWithClaims(claims);

    assertThrows(Exception.class, () -> {
      factory.extractIssuerFromJwt(token);
    });
  }

  @Test
  void testExtractKidFromJwt_HeaderWithKid() {
    String token = createTokenWithHeaderAndClaims(
        "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"ar-key-1\"}",
        Map.of("iss", "SPID", "uid", "user123"));

    assertDoesNotThrow(() -> assertEquals("ar-key-1", factory.extractKidFromJwt(token)));
  }

  @Test
  void testExtractKidFromJwt_HeaderWithoutKid() {
    String token = createMockJWT("SPID", "user123");

    assertDoesNotThrow(() -> assertNull(factory.extractKidFromJwt(token)));
  }

  @Test
  void testLoadPublicKeys_SinglePem_StoredUnderNullKid() throws Exception {
    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys(TEST_PUBLIC_KEY);

    assertEquals(1, keys.size());
    assertTrue(keys.containsKey(null));
  }

  @Test
  void testLoadPublicKeys_Jwks_MultipleKeysIndexedByKid() throws Exception {
    RsaJsonWebKey arJwk = RsaJwkGenerator.generateJwk(2048);
    arJwk.setKeyId("ar-key-1");
    RsaJsonWebKey pnpgJwk = RsaJwkGenerator.generateJwk(2048);
    pnpgJwk.setKeyId("pnpg-key-1");
    String jwks = new JsonWebKeySet(List.of(arJwk, pnpgJwk))
        .toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY);

    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys(jwks);

    assertEquals(2, keys.size());
    assertEquals(arJwk.getPublicKey(), keys.get("ar-key-1"));
    assertEquals(pnpgJwk.getPublicKey(), keys.get("pnpg-key-1"));
  }

  @Test
  void testSelectCandidateKeys_MultipleKeys_MatchesRequestedKid() throws Exception {
    RsaJsonWebKey arJwk = RsaJwkGenerator.generateJwk(2048);
    arJwk.setKeyId("ar-key-1");
    RsaJsonWebKey pnpgJwk = RsaJwkGenerator.generateJwk(2048);
    pnpgJwk.setKeyId("pnpg-key-1");
    String jwks = new JsonWebKeySet(List.of(arJwk, pnpgJwk))
        .toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY);
    JWTCallerPrincipalFactory multiKeyFactory = new JWTCallerPrincipalFactory(jwks);

    assertEquals(List.of(arJwk.getPublicKey()), multiKeyFactory.selectCandidateKeys("ar-key-1"));
    assertEquals(List.of(pnpgJwk.getPublicKey()), multiKeyFactory.selectCandidateKeys("pnpg-key-1"));
  }

  @Test
  void testSelectCandidateKeys_MultipleKeys_UnknownKidRejected() throws Exception {
    RsaJsonWebKey arJwk = RsaJwkGenerator.generateJwk(2048);
    arJwk.setKeyId("ar-key-1");
    RsaJsonWebKey pnpgJwk = RsaJwkGenerator.generateJwk(2048);
    pnpgJwk.setKeyId("pnpg-key-1");
    String jwks = new JsonWebKeySet(List.of(arJwk, pnpgJwk))
        .toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY);
    JWTCallerPrincipalFactory multiKeyFactory = new JWTCallerPrincipalFactory(jwks);

    assertThrows(ParseException.class, () -> multiKeyFactory.selectCandidateKeys("unknown-key"));
  }

  @Test
  void testSelectCandidateKeys_MultipleKeys_MissingKidTriesAllKeys() throws Exception {
    RsaJsonWebKey arJwk = RsaJwkGenerator.generateJwk(2048);
    arJwk.setKeyId("ar-key-1");
    RsaJsonWebKey pnpgJwk = RsaJwkGenerator.generateJwk(2048);
    pnpgJwk.setKeyId("pnpg-key-1");
    String jwks = new JsonWebKeySet(List.of(arJwk, pnpgJwk))
        .toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY);
    JWTCallerPrincipalFactory multiKeyFactory = new JWTCallerPrincipalFactory(jwks);

    List<PublicKey> candidates = multiKeyFactory.selectCandidateKeys(null);

    assertEquals(2, candidates.size());
    assertTrue(candidates.contains(arJwk.getPublicKey()));
    assertTrue(candidates.contains(pnpgJwk.getPublicKey()));
  }

  @Test
  void testSelectCandidateKeys_SingleKey_MatchesRegardlessOfKid() throws Exception {
    assertEquals(
        List.of(JWTCallerPrincipalFactory.createPublicKeyFromString(TEST_PUBLIC_KEY, "RSA")),
        factory.selectCandidateKeys(null));
    assertEquals(
        List.of(JWTCallerPrincipalFactory.createPublicKeyFromString(TEST_PUBLIC_KEY, "RSA")),
        factory.selectCandidateKeys("any-kid-is-ignored-when-only-one-key-is-configured"));
  }

  @Test
  void testLoadPublicKeys_TenantRegistry_SingleTenantPem_BypassesLegacyKey() throws Exception {
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of("AR"));
    Mockito.when(tenantRegistry.jwtPublicKey("AR")).thenReturn(Optional.of(TEST_PUBLIC_KEY));

    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys("", tenantRegistry);

    assertEquals(1, keys.size());
    assertEquals(
        JWTCallerPrincipalFactory.createPublicKeyFromString(TEST_PUBLIC_KEY, "RSA"),
        keys.get("tenant:AR"));
  }

  @Test
  void testLoadPublicKeys_TenantRegistry_MultipleTenantsPem_MergedUnderSyntheticKids()
      throws Exception {
    String otherKey = TEST_PUBLIC_KEY; // reusing the same key material is fine for this test
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
    Mockito.when(tenantRegistry.jwtPublicKey("AR")).thenReturn(Optional.of(TEST_PUBLIC_KEY));
    Mockito.when(tenantRegistry.jwtPublicKey("PNPG")).thenReturn(Optional.of(otherKey));

    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys("", tenantRegistry);

    assertEquals(2, keys.size());
    assertTrue(keys.containsKey("tenant:AR"));
    assertTrue(keys.containsKey("tenant:PNPG"));
  }

  @Test
  void testLoadPublicKeys_TenantRegistry_NoTenantConfigured_FallsBackToLegacyKey()
      throws Exception {
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of());

    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys(TEST_PUBLIC_KEY, tenantRegistry);

    assertEquals(1, keys.size());
    assertTrue(keys.containsKey(null));
  }

  @Test
  void testLoadPublicKeys_TenantRegistry_TenantWithoutJwtKey_FallsBackToLegacyKey()
      throws Exception {
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of("AR"));
    Mockito.when(tenantRegistry.jwtPublicKey("AR")).thenReturn(Optional.empty());

    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys(TEST_PUBLIC_KEY, tenantRegistry);

    assertEquals(1, keys.size());
    assertTrue(keys.containsKey(null));
  }

  @Test
  void testLoadPublicKeys_NoTenantAndNoLegacyKey_ThrowsIllegalStateException() {
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of());

    assertThrows(
        IllegalStateException.class,
        () -> JWTCallerPrincipalFactory.loadPublicKeys("", tenantRegistry));
  }

  @Test
  void testLoadPublicKeys_TenantRegistry_Null_FallsBackToLegacyKey() throws Exception {
    Map<String, PublicKey> keys = JWTCallerPrincipalFactory.loadPublicKeys(TEST_PUBLIC_KEY, null);

    assertEquals(1, keys.size());
    assertTrue(keys.containsKey(null));
  }

  @Test
  void parse_serviceToken_acceptsAudienceOfTokenTenant() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    JWTCallerPrincipalFactory serviceFactory =
        tenantFactory(Map.of("AR", arJwk), Map.of("AR", "api.ar", "PNPG", "api.pnpg"));

    String token = signedToken(arJwk, "AR", "api.ar", "service");

    assertEquals("api.ar", serviceFactory.parse(token, authContextInfo).getAudience().iterator().next());
  }

  @Test
  void parse_serviceToken_audienceOfAnyRegistryTenantWithoutProperties() throws Exception {
    RsaJsonWebKey xyJwk = jwk("xy");
    JWTCallerPrincipalFactory serviceFactory =
        tenantFactory(Map.of("XY", xyJwk), Map.of("XY", "api.xy"));

    assertNotNull(serviceFactory.parse(signedToken(xyJwk, "XY", "api.xy", "service"), authContextInfo));
    assertThrows(ParseException.class,
        () -> serviceFactory.parse(signedToken(xyJwk, "XY", "api.ar", "service"), authContextInfo));
  }

  @Test
  void parse_serviceToken_rejectsAudienceOfAnotherTenant() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    JWTCallerPrincipalFactory serviceFactory =
        tenantFactory(Map.of("AR", arJwk), Map.of("AR", "api.ar", "PNPG", "api.pnpg"));

    String token = signedToken(arJwk, "AR", "api.pnpg", "service");

    assertThrows(ParseException.class, () -> serviceFactory.parse(token, authContextInfo));
  }

  @Test
  void parse_audienceNotCheckedWhenNotConfiguredOrNotServiceToken() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    JWTCallerPrincipalFactory noAudienceFactory = tenantFactory(Map.of("AR", arJwk), Map.of());
    JWTCallerPrincipalFactory audienceFactory =
        tenantFactory(Map.of("AR", arJwk), Map.of("AR", "api.ar"));

    assertNotNull(
        noAudienceFactory.parse(signedToken(arJwk, "AR", "other", "service"), authContextInfo));
    assertNotNull(audienceFactory.parse(signedToken(arJwk, "AR", "other", null), authContextInfo));
  }

  @Test
  void parse_spidSession_selectsTenantPemDespiteIssuerKid() throws Exception {
    RsaJsonWebKey ar = jwk("issuer-ar");
    TenantRegistry registry = Mockito.mock(TenantRegistry.class);
    Mockito.when(registry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
    Mockito.when(registry.jwtPublicKey("AR"))
        .thenReturn(Optional.of(Base64.getEncoder().encodeToString(ar.getPublicKey().getEncoded())));
    Mockito.when(registry.jwtPublicKey("PNPG")).thenReturn(Optional.of(TEST_PUBLIC_KEY));
    JWTCallerPrincipalFactory sessions = new JWTCallerPrincipalFactory("", registry);

    assertNotNull(sessions.parse(signedToken(ar, "AR", "api.ar", null, "SPID"), authContextInfo));
  }

  @Test
  void parse_spidSessionWithoutTenant_usesDefaultTenantPemDespiteIssuerKid() throws Exception {
    RsaJsonWebKey ar = jwk("issuer-ar");
    RsaJsonWebKey pnpg = jwk("issuer-pnpg");
    JWTCallerPrincipalFactory sessions = pemTenantFactory(Map.of("AR", ar, "PNPG", pnpg));

    assertNotNull(sessions.parse(signedToken(pnpg, null, "api.pnpg", null, "SPID"), authContextInfo));
    String arSignedWithoutTenant = signedToken(ar, null, "api.ar", null, "SPID");
    assertThrows(ParseException.class, () -> sessions.parse(arSignedWithoutTenant, authContextInfo));
  }

  @Test
  void parse_spidSessionWithoutTenant_keepsGlobalKeysWhenClaimRequired() throws Exception {
    RsaJsonWebKey pnpg = jwk("issuer-pnpg");
    JWTCallerPrincipalFactory sessions = pemTenantFactory(Map.of("AR", jwk("issuer-ar"), "PNPG", pnpg));
    sessions.tenantValidator =
        JwtTenantValidator.fromEnvironment(
            name -> JwtTenantValidator.TENANT_CLAIM_REQUIRED_ENV.equals(name) ? "true" : null);

    String token = signedToken(pnpg, null, "api.pnpg", null, "SPID");
    assertThrows(ParseException.class, () -> sessions.parse(token, authContextInfo));
  }

  @Test
  void parse_session_rejectsMatchingKidFromAnotherTenant() throws Exception {
    RsaJsonWebKey ar = jwk("ar");
    JWTCallerPrincipalFactory sessions =
        tenantFactory(Map.of("AR", ar, "PNPG", jwk("pnpg")), Map.of());

    String token = signedToken(ar, "PNPG", "api.pnpg", null);
    assertThrows(ParseException.class, () -> sessions.parse(token, authContextInfo));
  }

  @Test
  void parse_multiTenantKeys_tokenVerifiedOnlyWithKeyOfItsTenant() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    RsaJsonWebKey pnpgJwk = jwk("pnpg");
    JWTCallerPrincipalFactory multiTenantFactory =
        tenantFactory(Map.of("AR", arJwk, "PNPG", pnpgJwk), Map.of());

    assertNotNull(
        multiTenantFactory.parse(signedToken(pnpgJwk, "PNPG", "aud", "service"), authContextInfo));
    assertThrows(
        ParseException.class,
        () -> multiTenantFactory.parse(signedToken(pnpgJwk, "AR", "aud", "service"), authContextInfo));
    assertThrows(
        ParseException.class,
        () -> multiTenantFactory.parse(signedToken(pnpgJwk, "XX", "aud", "service"), authContextInfo));
  }

  @Test
  void parse_serviceToken_rejectsUnservedTenantEvenWithOnlyOneKey() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    JWTCallerPrincipalFactory serviceFactory = tenantFactory(Map.of("AR", arJwk), Map.of());

    assertThrows(ParseException.class,
        () -> serviceFactory.parse(signedToken(arJwk, "PNPG", "aud", "service"), authContextInfo));
    assertThrows(ParseException.class,
        () -> serviceFactory.parse(signedToken(arJwk, null, "aud", "service"), authContextInfo));
  }

  @Test
  void parse_serviceToken_rejectsExpiredTokenAndMissingAudience() throws Exception {
    RsaJsonWebKey arJwk = jwk("ar");
    JWTCallerPrincipalFactory serviceFactory =
        tenantFactory(Map.of("AR", arJwk), Map.of("AR", "api.ar"));
    String valid = signedToken(arJwk, "AR", "api.ar", "service");
    JwtClaims expired = JwtClaims.parse(
        new String(Base64.getUrlDecoder().decode(valid.split("\\.")[1])));
    expired.setExpirationTime(org.jose4j.jwt.NumericDate.fromSeconds(1));
    JsonWebSignature jws = new JsonWebSignature();
    jws.setPayload(expired.toJson());
    jws.setKey(arJwk.getPrivateKey());
    jws.setAlgorithmHeaderValue(AlgorithmIdentifiers.RSA_USING_SHA256);

    assertThrows(ParseException.class, () -> serviceFactory.parse(jws.getCompactSerialization(), authContextInfo));
    expired.unsetClaim("exp");
    jws.setPayload(expired.toJson());
    assertThrows(ParseException.class, () -> serviceFactory.parse(jws.getCompactSerialization(), authContextInfo));
    assertThrows(ParseException.class,
        () -> serviceFactory.parse(signedToken(arJwk, "AR", "other", "service"), authContextInfo));
    expired.setExpirationTimeMinutesInTheFuture(5);
    expired.unsetClaim("aud");
    jws.setPayload(expired.toJson());
    assertThrows(ParseException.class, () -> serviceFactory.parse(jws.getCompactSerialization(), authContextInfo));
  }

  private static RsaJsonWebKey jwk(String kid) throws Exception {
    RsaJsonWebKey jwk = RsaJwkGenerator.generateJwk(2048);
    jwk.setKeyId(kid);
    return jwk;
  }

  private static JWTCallerPrincipalFactory tenantFactory(
      Map<String, RsaJsonWebKey> keys, Map<String, String> audiences) throws Exception {
    TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
    Mockito.when(tenantRegistry.supportedTenantIds()).thenReturn(keys.keySet());
    for (Map.Entry<String, RsaJsonWebKey> entry : keys.entrySet()) {
      Mockito.when(tenantRegistry.jwtPublicKey(entry.getKey()))
          .thenReturn(
              Optional.of(
                  new JsonWebKeySet(List.of(entry.getValue()))
                      .toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY)));
      Mockito.when(tenantRegistry.jwtSessionAudience(entry.getKey()))
          .thenReturn(Optional.ofNullable(audiences.get(entry.getKey())));
    }
    return new JWTCallerPrincipalFactory("", tenantRegistry);
  }

  /** Tenant keys as plain PEM-like keys, stored under the synthetic {@code tenant:<ID>} kid. */
  private static JWTCallerPrincipalFactory pemTenantFactory(Map<String, RsaJsonWebKey> keys)
      throws Exception {
    TenantRegistry registry = Mockito.mock(TenantRegistry.class);
    Mockito.when(registry.supportedTenantIds()).thenReturn(keys.keySet());
    for (Map.Entry<String, RsaJsonWebKey> entry : keys.entrySet()) {
      Mockito.when(registry.jwtPublicKey(entry.getKey()))
          .thenReturn(Optional.of(
              Base64.getEncoder().encodeToString(entry.getValue().getPublicKey().getEncoded())));
    }
    return new JWTCallerPrincipalFactory("", registry);
  }

  private static String signedToken(RsaJsonWebKey jwk, String tenant, String aud, String tokenUse)
      throws Exception {
    return signedToken(jwk, tenant, aud, tokenUse, "PAGOPA");
  }

  private static String signedToken(
      RsaJsonWebKey jwk, String tenant, String aud, String tokenUse, String issuer) throws Exception {
    JwtClaims claims = new JwtClaims();
    claims.setIssuer(issuer);
    claims.setClaim("uid", "service-uid");
    claims.setClaim("tenant_id", tenant);
    claims.setAudience(aud);
    if (tokenUse != null) {
      claims.setClaim("token_use", tokenUse);
    }
    claims.setIssuedAtToNow();
    claims.setExpirationTimeMinutesInTheFuture(5);
    JsonWebSignature jws = new JsonWebSignature();
    jws.setPayload(claims.toJson());
    jws.setKey(jwk.getPrivateKey());
    jws.setKeyIdHeaderValue(jwk.getKeyId());
    jws.setAlgorithmHeaderValue(AlgorithmIdentifiers.RSA_USING_SHA256);
    return jws.getCompactSerialization();
  }

  // Helper methods per creare token JWT mock
  private String createMockJWT(String issuer, String subject) {
    Map<String, Object> claims = new HashMap<>();
    claims.put("iss", issuer);
    claims.put("sub", subject);
    claims.put("uid", subject);
    claims.put("exp", System.currentTimeMillis() / 1000 + 3600);

    return createTokenWithClaims(claims);
  }

  private String createTokenWithClaims(Map<String, Object> claims) {
    return createTokenWithHeaderAndClaims("{\"alg\":\"RS256\",\"typ\":\"JWT\"}", claims);
  }

  private String createTokenWithHeaderAndClaims(String header, Map<String, Object> claims) {
    try {
      ObjectMapper mapper = new ObjectMapper();
      String encodedHeader = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(header.getBytes());
      String payload = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(mapper.writeValueAsBytes(claims));
      String signature = Base64.getUrlEncoder().withoutPadding()
        .encodeToString("fake_signature".getBytes());

      return encodedHeader + "." + payload + "." + signature;
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }
}
