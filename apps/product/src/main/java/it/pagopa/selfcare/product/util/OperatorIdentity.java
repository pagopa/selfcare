package it.pagopa.selfcare.product.util;

import io.quarkus.security.identity.SecurityIdentity;
import it.pagopa.selfcare.product.exception.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonString;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.jwt.JsonWebToken;

/**
 * Person who performs an audited operation. Service tokens can carry the same role and are refused
 * here because their operation allowlist is only logged unless its enforcement is enabled.
 */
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
      throw new ForbiddenException("This operation requires the token of an operator");
    }
    String operatorId = claim(jwt, USER_ID_CLAIM);
    if (operatorId == null || operatorId.isBlank()) {
      throw new ForbiddenException("The token does not identify the operator");
    }
    return operatorId;
  }

  private static String claim(JsonWebToken jwt, String name) {
    Object value = jwt.getClaim(name);
    if (value instanceof JsonString jsonString) {
      return jsonString.getString();
    }
    return value == null ? null : value.toString();
  }
}
