package it.pagopa.selfcare.security;

import io.quarkus.security.identity.CurrentIdentityAssociation;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.mutiny.Uni;
import jakarta.inject.Inject;
import jakarta.json.JsonString;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;
import org.jboss.resteasy.reactive.server.SimpleResourceInfo;

/**
 * Restricts tokens with {@code token_use=service} (issued by Auth {@code POST /token/service}) to
 * the operations listed in {@code selfcare.security.service-token.allowed-operations}, by resource
 * method name (the OpenAPI {@code operationId}).
 *
 * <p>Operations outside the allowlist are logged unless
 * {@code selfcare.security.service-token.enforce=true}, which rejects them with {@code 403}.
 * An absent allowlist disables audit mode but denies every service operation in enforcement mode.
 * Other tokens are never affected.
 */
public class ServiceTokenAuthorizationFilter {

  static final String TOKEN_USE_CLAIM = "token_use";
  static final String SERVICE_TOKEN_USE = "service";
  private static final Logger LOG = Logger.getLogger(ServiceTokenAuthorizationFilter.class);

  @Inject CurrentIdentityAssociation identityAssociation;

  @ConfigProperty(name = "selfcare.security.service-token.allowed-operations")
  Optional<Set<String>> allowedOperations;

  @ConfigProperty(name = "selfcare.security.service-token.enforce", defaultValue = "false")
  boolean enforce;

  @ServerRequestFilter(priority = Priorities.AUTHORIZATION)
  public Uni<Response> authorizeServiceToken(SimpleResourceInfo resourceInfo) {
    if (allowedOperations.isEmpty() && !enforce) {
      return Uni.createFrom().nullItem();
    }
    return identityAssociation
        .getDeferredIdentity()
        .map(identity -> authorize(identity, resourceInfo == null ? null : resourceInfo.getMethodName()));
  }

  Response authorize(SecurityIdentity identity, String operation) {
    if (identity == null
        || !(identity.getPrincipal() instanceof JsonWebToken jwt)
        || !isServiceToken(jwt.getClaim(TOKEN_USE_CLAIM))
        || (operation != null && allowedOperations.orElse(Set.of()).contains(operation))) {
      return null;
    }
    if (!enforce) {
      LOG.warnf("Service token used on operation '%s' outside the allowlist", operation);
      return null;
    }
    LOG.warnf("Service token rejected on operation '%s' outside the allowlist", operation);
    return Response.status(Response.Status.FORBIDDEN)
        .type("application/problem+json")
        .entity(
            Map.of(
                "title", Response.Status.FORBIDDEN.getReasonPhrase(),
                "status", Response.Status.FORBIDDEN.getStatusCode(),
                "detail", "Operation not allowed for service tokens"))
        .build();
  }

  static boolean isServiceToken(Object tokenUse) {
    Object value = tokenUse instanceof JsonString jsonString ? jsonString.getString() : tokenUse;
    return SERVICE_TOKEN_USE.equals(value);
  }
}
