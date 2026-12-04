package it.pagopa.selfcare.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.quarkus.security.identity.SecurityIdentity;
import it.pagopa.selfcare.tenant.TenantContext;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class JwtTenantValidationFilterTest {

  @Mock SecurityIdentity securityIdentity;
  @Mock JsonWebToken jsonWebToken;
  @Mock ContainerRequestContext requestContext;
  @Mock TenantContext tenantContext;

  private JwtTenantValidationFilter filter;

  @BeforeEach
  void setUp() {
    filter = new JwtTenantValidationFilter();
    filter.securityIdentity = securityIdentity;
    filter.tenantContext = tenantContext;
  }

  @Test
  void filter_acceptsMatchingTenant() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn("AR");
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn("AR");

    filter.filter(requestContext);

    verify(requestContext).getHeaderString("X-Tenant-Id");
    verify(tenantContext).setTenantId("AR");
  }

  @Test
  void filter_defaultsMissingTenantClaimToPnpg() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn(null);
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn("PNPG");

    filter.filter(requestContext);

    verify(requestContext).getHeaderString("X-Tenant-Id");
    verify(tenantContext).setTenantId("PNPG");
  }

  @Test
  void filter_rejectsTenantMismatch() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn("AR");
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn("PNPG");

    filter.filter(requestContext);

    var responseCaptor =
        org.mockito.ArgumentCaptor.forClass(Response.class);
    verify(requestContext).abortWith(responseCaptor.capture());
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), responseCaptor.getValue().getStatus());
  }

  @Test
  void filter_rejectsMissingTenantHeader() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn(null);
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn(null);

    filter.filter(requestContext);

    var responseCaptor = org.mockito.ArgumentCaptor.forClass(Response.class);
    verify(requestContext).abortWith(responseCaptor.capture());
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), responseCaptor.getValue().getStatus());
  }

  @Test
  void filter_acceptsTenantHeaderWithDifferentCase() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn("AR");
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn("ar");

    filter.filter(requestContext);

    verify(tenantContext).setTenantId("AR");
    verify(requestContext, never()).abortWith(any());
  }

  @Test
  void filter_rejectsServiceTokenTenantMismatch() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("PAGOPA");
    when(jsonWebToken.getClaim("token_use")).thenReturn("service");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn("AR");
    when(requestContext.getHeaderString("X-Tenant-Id")).thenReturn("PNPG");

    filter.filter(requestContext);

    var responseCaptor = org.mockito.ArgumentCaptor.forClass(Response.class);
    verify(requestContext).abortWith(responseCaptor.capture());
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), responseCaptor.getValue().getStatus());
  }

  @Test
  void filter_skipsPagopaTokenThatIsNotAServiceToken() {
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("PAGOPA");
    when(jsonWebToken.getClaim("token_use")).thenReturn(null);

    filter.filter(requestContext);

    verify(requestContext, never()).abortWith(any());
    verify(tenantContext, never()).setTenantId(any());
  }

  @Test
  void filter_rejectsMissingTenantClaimWhenClaimIsRequired() {
    filter.tenantValidator =
        JwtTenantValidator.fromEnvironment(Map.of("JWT_TENANT_CLAIM_REQUIRED", "true")::get);
    when(securityIdentity.getPrincipal()).thenReturn(jsonWebToken);
    when(jsonWebToken.getIssuer()).thenReturn("SPID");
    when(jsonWebToken.getClaim("tenant_id")).thenReturn(null);

    filter.filter(requestContext);

    var responseCaptor = org.mockito.ArgumentCaptor.forClass(Response.class);
    verify(requestContext).abortWith(responseCaptor.capture());
    assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), responseCaptor.getValue().getStatus());
    verify(tenantContext, never()).setTenantId(any());
  }
}
