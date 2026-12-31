package it.pagopa.selfcare.onboarding.service.helper;

import io.quarkus.security.ForbiddenException;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonString;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.jwt.JsonWebToken;

/**
 * Person who performs an audited operation. Service tokens can carry the same role and are refused
 * here because their operation allowlist is only logged unless its enforcement is enabled.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = {@Inject})
public class OperatorIdentity {

  private static final String TOKEN_USE_CLAIM = "token_use";
  private static final String SERVICE_TOKEN_USE = "service";
  private static final String USER_ID_CLAIM = "uid";

  private final SecurityIdentity securityIdentity;

  public String requiredOperatorId() {
    if (!(securityIdentity.getPrincipal() instanceof JsonWebToken jwt)
        || SERVICE_TOKEN_USE.equals(claim(jwt, TOKEN_USE_CLAIM))) {
      throw denied("This operation requires the token of an operator");
    }
    String operatorId = claim(jwt, USER_ID_CLAIM);
    if (operatorId == null || operatorId.isBlank()) {
      throw denied("The token does not identify the operator");
    }
    return operatorId;
  }

  private static ForbiddenException denied(String reason) {
    log.warn("event=operation_denied reason={}", reason);
    return new ForbiddenException(reason);
  }

  private static String claim(JsonWebToken jwt, String name) {
    Object value = jwt.getClaim(name);
    if (value instanceof JsonString jsonString) {
      return jsonString.getString();
    }
    return value == null ? null : value.toString();
  }
}
