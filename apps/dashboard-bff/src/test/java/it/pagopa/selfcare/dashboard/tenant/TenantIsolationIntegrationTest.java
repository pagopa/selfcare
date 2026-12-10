package it.pagopa.selfcare.dashboard.tenant;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.util.ResourceUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tenant isolation through the real security filter chain: each tenant has its own
 * JWT verification key and its own dashboard settings (here, the Zendesk support configuration).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(locations = "classpath:tenant-test.properties")
class TenantIsolationIntegrationTest {

    private static final String SUPPORT_REQUEST = """
            {"email":"test@test.it","productId":"prod-io"}
            """;
    private static final KeyPair AR_KEYS = generateKeyPair();
    private static final KeyPair PNPG_KEYS = generateKeyPair();

    @Autowired
    private MockMvc mockMvc;

    @DynamicPropertySource
    static void tenantKeys(DynamicPropertyRegistry registry) throws IOException {
        String exchangePrivateKey = Files.readString(ResourceUtils.getFile("classpath:certs/PKCS8key.pem").toPath());
        registry.add("JWT_PUBLIC_KEY_AR", () -> pem(AR_KEYS.getPublic()));
        registry.add("JWT_PUBLIC_KEY_PNPG", () -> pem(PNPG_KEYS.getPublic()));
        registry.add("JWT_TOKEN_EXCHANGE_PRIVATE_KEY_AR", () -> exchangePrivateKey);
        registry.add("JWT_TOKEN_EXCHANGE_PRIVATE_KEY_PNPG", () -> exchangePrivateKey);
    }

    @Test
    void arRequestUsesArSettings() throws Exception {
        mockMvc.perform(supportRequest(token(AR_KEYS.getPrivate(), "AR"), "AR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.redirectUrl").value("https://selfcare.assistenza.pagopa.it/hc/it/requests/new?product=prod-io"));
    }

    @Test
    void pnpgRequestUsesPnpgSettings() throws Exception {
        mockMvc.perform(supportRequest(token(PNPG_KEYS.getPrivate(), "PNPG"), "PNPG"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.redirectUrl").value("https://send.assistenza.pagopa.it/hc/it/requests/new?product=prod-io"));
    }

    @Test
    void rejectsTokenSignedWithAnotherTenantKey() throws Exception {
        mockMvc.perform(supportRequest(token(AR_KEYS.getPrivate(), "PNPG"), "PNPG"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsTenantHeaderNotMatchingTokenClaim() throws Exception {
        mockMvc.perform(supportRequest(token(PNPG_KEYS.getPrivate(), "AR"), "PNPG"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsRequestWithoutTenantHeader() throws Exception {
        mockMvc.perform(supportRequest(token(AR_KEYS.getPrivate(), "AR"), null))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsDuplicatedTenantHeader() throws Exception {
        mockMvc.perform(supportRequest(token(AR_KEYS.getPrivate(), "AR"), "AR").header("X-Tenant-Id", "PNPG"))
                .andExpect(status().isBadRequest());
    }

    private static MockHttpServletRequestBuilder supportRequest(String token, String tenantId) {
        MockHttpServletRequestBuilder request = post("/v1/support")
                .contentType(MediaType.APPLICATION_JSON)
                .content(SUPPORT_REQUEST)
                .header("Authorization", "Bearer " + token);
        return tenantId == null ? request : request.header("X-Tenant-Id", tenantId);
    }

    private static String token(PrivateKey signingKey, String tenantId) {
        return Jwts.builder()
                .setIssuer("SPID")
                .setIssuedAt(new Date())
                .setExpiration(Date.from(Instant.now().plusSeconds(300)))
                .claim("uid", UUID.randomUUID().toString())
                .claim("name", "Mario")
                .claim("family_name", "Rossi")
                .claim("fiscal_number", "RSSMRA80A01H501U")
                .claim("tenant_id", tenantId)
                .signWith(signingKey, SignatureAlgorithm.RS256)
                .compact();
    }

    private static String pem(PublicKey publicKey) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(publicKey.getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
