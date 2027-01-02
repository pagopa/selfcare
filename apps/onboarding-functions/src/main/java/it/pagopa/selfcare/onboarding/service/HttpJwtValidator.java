package it.pagopa.selfcare.onboarding.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.azure.functions.ExecutionContext;
import com.microsoft.azure.functions.HttpRequestMessage;
import com.microsoft.azure.functions.HttpStatus;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import it.pagopa.selfcare.onboarding.config.JwtValidationConfig;
import it.pagopa.selfcare.onboarding.context.HttpTenantContext;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.InvalidTenantClaimException;
import it.pagopa.selfcare.tenant.JwtTenantClaimResolver;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.enterprise.context.ApplicationScoped;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Authenticates the bearer JWT of an HTTP-triggered function request. */
@ApplicationScoped
public class HttpJwtValidator {

  static final String AUTHORIZATION_HEADER = "Authorization";
  private static final String BEARER_PREFIX = "Bearer ";
  private static final String EXPECTED_ALGORITHM = "RS256";

  private final JwtValidationConfig config;
  private final ObjectMapper objectMapper;
  private final TenantRegistry tenantRegistry;

  public HttpJwtValidator(
      JwtValidationConfig config, ObjectMapper objectMapper, TenantRegistry tenantRegistry) {
    this.config = config;
    this.objectMapper = objectMapper;
    this.tenantRegistry = tenantRegistry;
  }

  /**
   * Validates both the tenant header and the JWT. A rejected result carries the response that must
   * be sent immediately; otherwise it carries the caller identity built from the verified claims.
   */
  public HttpAuthorization authenticate(HttpRequestMessage<?> request, ExecutionContext context) {
    return authenticate(request, context, null);
  }

  public HttpAuthorization authenticate(
      HttpRequestMessage<?> request, ExecutionContext context, String functionName) {
    final String headerTenant;
    try {
      headerTenant = TenantContext.resolve(HttpTenantContext.tenantHeader(request));
    } catch (IllegalArgumentException exception) {
      context.getLogger().warning("Rejected request with missing or unsupported tenant");
      return HttpAuthorization.rejected(
          request
              .createResponseBuilder(HttpStatus.BAD_REQUEST)
              .body("Invalid tenant context")
              .build());
    }

    try {
      Claims claims = verifiedClaims(request, headerTenant);
      if (!operationAllowed(claims, functionName)) {
        context.getLogger().warning("Service token policy violation on " + functionName);
        if (config.serviceEnforce()) {
          return HttpAuthorization.rejected(
              request.createResponseBuilder(HttpStatus.FORBIDDEN).body("Forbidden").build());
        }
      }
      JwtTenantClaimResolver.Resolution tokenTenant =
          tenantClaimResolver(headerTenant).resolve(claims.get(JwtTenantClaimResolver.TENANT_CLAIM));
      return HttpAuthorization.authorized(
          CallerIdentity.fromClaims(
              claims, tokenTenant.tenantId(),
              tokenTenant.source() == JwtTenantClaimResolver.Source.CLAIM
                  ? CallerIdentity.TENANT_SOURCE_CLAIM
                  : CallerIdentity.TENANT_SOURCE_HEADER));
    } catch (JwtException | InvalidTenantClaimException | IllegalArgumentException exception) {
      context.getLogger().warning(() -> "Rejected request with invalid JWT: " + exception.getMessage());
      return HttpAuthorization.rejected(
          request
              .createResponseBuilder(HttpStatus.UNAUTHORIZED)
              .header("WWW-Authenticate", "Bearer")
              .body("Unauthorized")
              .build());
    }
  }

  private Claims verifiedClaims(HttpRequestMessage<?> request, String headerTenant) {
    String token = extractBearerToken(request);
    requireAlgorithm(token);

    Claims claims =
        Jwts.parser()
            .setSigningKey(verificationKey(headerTenant))
            .parseClaimsJws(token)
            .getBody();

    if (claims.getExpiration() == null) {
      throw new JwtException("Missing exp claim");
    }
    if (isBlank(claims.getIssuer()) || !allowedIssuers().contains(claims.getIssuer())) {
      throw new JwtException("Unexpected issuer");
    }
    if (isBlank(claims.get(CallerIdentity.UID_CLAIM, String.class))) {
      throw new JwtException("Missing uid claim");
    }

    JwtTenantClaimResolver.Resolution tokenTenant =
        tenantClaimResolver(headerTenant).resolve(claims.get(JwtTenantClaimResolver.TENANT_CLAIM));
    if (!tokenTenant.tenantId().equals(headerTenant)) {
      throw new JwtException("Tenant claim does not match tenant header");
    }
    if (isServiceToken(claims)) {
      if (!"PAGOPA".equals(claims.getIssuer())
          || tokenTenant.source() != JwtTenantClaimResolver.Source.CLAIM) {
        throw new JwtException("Invalid service token issuer or tenant");
      }
      // The expected aud is the one Auth sets: registry jwt.session.audience of the token tenant.
      Optional<String> expected = tenantRegistry.jwtSessionAudience(tokenTenant.tenantId());
      boolean audienceConfigured = expected.isPresent()
          || tenantRegistry.supportedTenantIds().stream()
              .anyMatch(tenant -> tenantRegistry.jwtSessionAudience(tenant).isPresent());
      if (audienceConfigured) {
        Object audience = claims.get(Claims.AUDIENCE);
        boolean matches = expected.isPresent() && (audience instanceof String value
            ? expected.get().equals(value)
            : audience instanceof Collection<?> values && values.contains(expected.get()));
        if (!matches) {
          throw new JwtException("Unexpected service token audience");
        }
      }
    }
    return claims;
  }

  private boolean operationAllowed(Claims claims, String functionName) {
    if (isServiceToken(claims)) {
      return functionName != null && config.serviceAllowedOperations().contains(functionName);
    }
    return !"Notification".equals(functionName)
        || (config.legacyServiceTokenEnabled() && "SPID".equals(claims.getIssuer()));
  }

  private static boolean isServiceToken(Claims claims) {
    return "service".equals(claims.get("token_use"));
  }

  /**
   * Tokens without the {@code tenant_id} claim (PNPG SPID hub, AR backstage) are attributed to the
   * {@code X-Tenant-Id} tenant: this is safe because the signature has already been verified with
   * the public key of that tenant, so a token issued for another tenant (different key) is rejected.
   */
  private JwtTenantClaimResolver tenantClaimResolver(String headerTenant) {
    return JwtTenantClaimResolver.of(
        headerTenant,
        tenantRegistry.supportedTenantIds(),
        config.tenantClaimRequired());
  }

  private String extractBearerToken(HttpRequestMessage<?> request) {
    Map<String, String> headers = request.getHeaders();
    String authorization =
        headers == null
            ? null
            : headers.entrySet().stream()
                .filter(entry -> AUTHORIZATION_HEADER.equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    if (authorization == null
        || !authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
      throw new JwtException("Missing bearer token");
    }

    String token = authorization.substring(BEARER_PREFIX.length()).trim();
    if (token.isEmpty()) {
      throw new JwtException("Missing bearer token");
    }
    return token;
  }

  private void requireAlgorithm(String token) {
    String[] parts = token.split("\\.", -1);
    if (parts.length != 3) {
      throw new JwtException("Malformed token");
    }
    try {
      JsonNode header =
          objectMapper.readTree(
              new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
      if (!EXPECTED_ALGORITHM.equals(header.path("alg").asText())) {
        throw new JwtException("Unexpected signing algorithm");
      }
    } catch (JwtException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new JwtException("Malformed token header");
    }
  }

  /** Public key named by {@code <tenant>.jwt.publicKeyEnvVar} of {@code TENANT_REGISTRY_JSON}. */
  private PublicKey verificationKey(String tenant) {
    String publicKey =
        tenantRegistry
            .jwtPublicKey(tenant)
            .orElseThrow(() -> new JwtException("No verification key configured for tenant"));
    return toPublicKey(publicKey);
  }

  private PublicKey toPublicKey(String pem) {
    try {
      String base64 = pem.replaceAll("-----(BEGIN|END)[A-Z ]*-----", "").replaceAll("\\s", "");
      return KeyFactory.getInstance("RSA")
          .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
    } catch (Exception exception) {
      throw new IllegalArgumentException("Invalid JWT public key configuration");
    }
  }

  private Set<String> allowedIssuers() {
    Set<String> issuers =
        config.allowedIssuers().stream()
            .filter(Objects::nonNull)
            .map(String::trim)
            .filter(value -> !value.isBlank())
            .collect(Collectors.toUnmodifiableSet());
    if (issuers.isEmpty()) {
      throw new IllegalArgumentException("No JWT issuer configured");
    }
    return issuers;
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
