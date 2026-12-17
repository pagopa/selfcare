package it.pagopa.selfcare.commons.web.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.impl.DefaultClaims;
import it.pagopa.selfcare.commons.base.security.SelfCareUser;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith({MockitoExtension.class})
class PagopaJwtAuthenticationStrategyTest {

    private static final String MDC_UID = "uid";
    private static final String CLAIM_UID = "uid";
    private static final String CLAIM_EMAIL = "email";
    private static final String CLAIM_NAME = "name";
    private static final String CLAIM_SURNAME = "family_name";

    @InjectMocks
    private PagopaJwtAuthenticationStrategy pagopaJwtAuthenticationStrategy;

    @Mock
    private JwtService jwtServiceMock;

    @Mock
    private AuthoritiesRetriever authoritiesRetrieverMock;


    @AfterEach
    void cleanUp() {
        MDC.clear();
    }


    @Test
    void authenticate_nullAuth() {
        // given
        JwtAuthenticationToken authentication = null;
        // when
        Executable executable = () -> pagopaJwtAuthenticationStrategy.authenticate(authentication);
        // then
        assertThrows(RuntimeException.class, executable);
        verifyNoInteractions(jwtServiceMock, authoritiesRetrieverMock);
    }


    @Test
    void authenticate_invalidToken() {
        // given
        String token = "token";
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(token);
        doThrow(RuntimeException.class)
                .when(jwtServiceMock)
                .getClaims(Mockito.any());
        // when
        Executable executable = () -> pagopaJwtAuthenticationStrategy.authenticate(authentication);
        // then
        assertThrows(JwtAuthenticationException.class, executable);
        assertNull(MDC.get(MDC_UID));
        verify(jwtServiceMock, times(1))
                .getClaims(token);
        verifyNoMoreInteractions(jwtServiceMock);
        verifyNoInteractions(authoritiesRetrieverMock);
    }


    @Test
    void authenticate_koAuthoritiesRetriever() {
        // given
        String token = "token";
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(token);
        when(jwtServiceMock.getClaims(any()))
                .thenReturn(mock(Claims.class));
        doThrow(RuntimeException.class)
                .when(authoritiesRetrieverMock)
                .retrieveAuthorities();
        // when
        Executable executable = () -> pagopaJwtAuthenticationStrategy.authenticate(authentication);
        // then
        assertThrows(AuthoritiesRetrieverException.class, executable);
        assertNull(MDC.get(MDC_UID));
        verify(jwtServiceMock, times(1))
                .getClaims(token);
        verify(authoritiesRetrieverMock, times(1))
                .retrieveAuthorities();
        verifyNoMoreInteractions(jwtServiceMock, authoritiesRetrieverMock);
    }


    @Test
    void authenticate_nullUidAndNullAuthorities() {
        // given
        String token = "token";
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(token);
        when(jwtServiceMock.getClaims(any()))
                .thenReturn(mock(Claims.class));
        // when
        Authentication authenticate = pagopaJwtAuthenticationStrategy.authenticate(authentication);
        // then
        assertNull(MDC.get(MDC_UID));
        assertNotNull(authenticate);
        assertEquals(token, authenticate.getCredentials());
        assertEquals(SelfCareUser.class, authenticate.getPrincipal().getClass());
        assertEquals("uid_not_provided", ((SelfCareUser) authenticate.getPrincipal()).getId());
        assertNotNull(authenticate.getAuthorities());
        assertTrue(authenticate.getAuthorities().isEmpty());
        verify(jwtServiceMock, times(1))
                .getClaims(token);
        verify(authoritiesRetrieverMock, times(1))
                .retrieveAuthorities();
        verifyNoMoreInteractions(jwtServiceMock, authoritiesRetrieverMock);
    }


    @Test
    void authenticate() {
        // given
        String token = "token";
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(token);
        String uid = "uid";
        String email = "email@prova.com";
        String name = "name";
        String surname = "family_name";
        when(jwtServiceMock.getClaims(any())).thenReturn(new DefaultClaims(Map.of(CLAIM_UID, uid,
                        CLAIM_EMAIL, email,
                        CLAIM_NAME, name)));

        String role = "role";
        when(authoritiesRetrieverMock.retrieveAuthorities())
                .thenReturn(List.of(new SimpleGrantedAuthority(role), new SimpleGrantedAuthority(role), new SimpleGrantedAuthority(role)));
        // when
        Authentication authenticate = pagopaJwtAuthenticationStrategy.authenticate(authentication);
        // then
        assertEquals(uid, MDC.get(MDC_UID));
        assertNotNull(authenticate);
        assertEquals(token, authenticate.getCredentials());
        assertEquals(SelfCareUser.class, authenticate.getPrincipal().getClass());
        assertEquals(uid, ((SelfCareUser) authenticate.getPrincipal()).getId());
        assertEquals(email, ((SelfCareUser) authenticate.getPrincipal()).getEmail());
        assertEquals(name, ((SelfCareUser) authenticate.getPrincipal()).getUserName());
        assertNull(((SelfCareUser) authenticate.getPrincipal()).getSurname());
        assertNotNull(authenticate.getAuthorities());
        assertEquals(3, authenticate.getAuthorities().size());
        authenticate.getAuthorities().forEach(grantedAuthority -> assertEquals(role, grantedAuthority.getAuthority()));
        verify(jwtServiceMock, times(1))
                .getClaims(token);
        verify(authoritiesRetrieverMock, times(1))
                .retrieveAuthorities();
        verifyNoMoreInteractions(jwtServiceMock, authoritiesRetrieverMock);
    }

    @Test
    void authenticateMarksOnlyVerifiedServiceTokens() {
        JwtAuthenticationToken request = new JwtAuthenticationToken("token");
        when(jwtServiceMock.getClaims("token"))
                .thenReturn(new DefaultClaims(Map.of(CLAIM_UID, "machine", "token_use", "service")))
                .thenReturn(new DefaultClaims(Map.of(CLAIM_UID, "legacy")));

        assertTrue(pagopaJwtAuthenticationStrategy.authenticate(request).isServiceToken());
        assertFalse(pagopaJwtAuthenticationStrategy.authenticate(request).isServiceToken());
    }

    @Test
    void authenticate_rejectsTenantHeaderThatDoesNotMatchJwtClaim() {
        TenantRegistry tenantRegistry = Mockito.mock(TenantRegistry.class);
        ObjectProvider<TenantRegistry> tenantRegistryProvider = Mockito.mock(ObjectProvider.class);
        when(tenantRegistryProvider.getIfAvailable()).thenReturn(tenantRegistry);
        when(tenantRegistry.isConfigured()).thenReturn(true);
        when(tenantRegistry.normalizeAndValidate("AR")).thenReturn("AR");
        when(tenantRegistry.normalizeAndValidate("PNPG")).thenReturn("PNPG");
        when(jwtServiceMock.getClaims("token", "PNPG"))
                .thenReturn(new DefaultClaims(Map.of("tenant_id", "AR")));
        PagopaJwtAuthenticationStrategy strategy =
                new PagopaJwtAuthenticationStrategy(
                        jwtServiceMock, authoritiesRetrieverMock, tenantRegistryProvider, "AR");
        JwtAuthenticationToken authentication = new JwtAuthenticationToken("token", "PNPG");

        assertThrows(TenantValidationException.class, () -> strategy.authenticate(authentication));
        verifyNoInteractions(authoritiesRetrieverMock);
    }

    @Test
    void rejectsUnboundMachineTokensWhenTenantClaimIsRequired() {
        TenantRegistry registry = mock(TenantRegistry.class);
        ObjectProvider<TenantRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        when(registry.isConfigured()).thenReturn(true);
        when(jwtServiceMock.getClaims("token", "AR")).thenReturn(new DefaultClaims());
        var strategy = new PagopaJwtAuthenticationStrategy(
                jwtServiceMock, authoritiesRetrieverMock, provider, "AR");
        org.springframework.test.util.ReflectionTestUtils.setField(strategy, "tenantClaimRequired", true);

        assertThrows(TenantValidationException.class,
                () -> strategy.authenticate(new JwtAuthenticationToken("token", "AR")));
        verifyNoInteractions(authoritiesRetrieverMock);
    }

}
