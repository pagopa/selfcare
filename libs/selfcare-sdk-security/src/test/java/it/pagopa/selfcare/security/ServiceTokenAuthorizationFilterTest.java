package it.pagopa.selfcare.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

import io.quarkus.security.identity.SecurityIdentity;
import java.util.Optional;
import java.util.Set;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ServiceTokenAuthorizationFilterTest {

  @Mock SecurityIdentity identity;
  @Mock JsonWebToken jwt;

  private ServiceTokenAuthorizationFilter filter;

  @BeforeEach
  void setUp() {
    filter = new ServiceTokenAuthorizationFilter();
    filter.allowedOperations = Optional.of(Set.of("getProductById"));
    when(identity.getPrincipal()).thenReturn(jwt);
  }

  @Test
  void authorize_allowsServiceTokenOnAllowedOperation() {
    filter.enforce = true;
    when(jwt.getClaim("token_use")).thenReturn("service");

    assertNull(filter.authorize(identity, "getProductById"));
  }

  @Test
  void authorize_rejectsServiceTokenOutsideAllowlistWhenEnforced() {
    filter.enforce = true;
    when(jwt.getClaim("token_use")).thenReturn("service");

    assertEquals(403, filter.authorize(identity, "deleteProduct").getStatus());
  }

  @Test
  void authorize_onlyLogsServiceTokenOutsideAllowlistWhenNotEnforced() {
    when(jwt.getClaim("token_use")).thenReturn("service");

    assertNull(filter.authorize(identity, "deleteProduct"));
  }

  @Test
  void authorize_ignoresOtherTokens() {
    filter.enforce = true;
    when(jwt.getClaim("token_use")).thenReturn(null);

    assertNull(filter.authorize(identity, "deleteProduct"));
  }

  @Test
  void authorize_enforcementWithoutAllowlistFailsClosed() {
    filter.enforce = true;
    filter.allowedOperations = Optional.empty();
    when(jwt.getClaim("token_use")).thenReturn("service");

    assertEquals(403, filter.authorize(identity, "getProductById").getStatus());
    assertEquals(403, filter.authorize(identity, null).getStatus());
  }
}
