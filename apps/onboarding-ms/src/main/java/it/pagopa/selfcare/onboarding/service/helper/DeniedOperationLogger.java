package it.pagopa.selfcare.onboarding.service.helper;

import io.quarkus.security.spi.runtime.AuthorizationFailureEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.owasp.encoder.Encode;

/** Leaves a trace of the operations refused because of the role, that never reach their service. */
@Slf4j
@ApplicationScoped
public class DeniedOperationLogger {

  void onDenied(@Observes AuthorizationFailureEvent event) {
    Object userId =
        event.getSecurityIdentity() != null
                && event.getSecurityIdentity().getPrincipal() instanceof JsonWebToken jwt
            ? jwt.getClaim("uid")
            : null;
    log.warn(
        "event=operation_denied operatorId={} roles={}",
        Encode.forJava(String.valueOf(userId)),
        event.getSecurityIdentity() == null ? null : event.getSecurityIdentity().getRoles());
  }
}
