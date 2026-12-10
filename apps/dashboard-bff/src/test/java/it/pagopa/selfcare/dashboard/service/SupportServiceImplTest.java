package it.pagopa.selfcare.dashboard.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import it.pagopa.selfcare.dashboard.client.UserRegistryRestClient;
import it.pagopa.selfcare.dashboard.exception.ResourceNotFoundException;
import it.pagopa.selfcare.dashboard.model.support.SupportRequest;
import it.pagopa.selfcare.dashboard.model.support.SupportResponse;
import it.pagopa.selfcare.dashboard.model.user.User;
import it.pagopa.selfcare.dashboard.tenant.DashboardTenantSettings;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.util.EnumSet;
import java.util.UUID;

import static it.pagopa.selfcare.dashboard.model.user.User.Fields.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class SupportServiceImplTest extends BaseServiceTest {

    @InjectMocks
    SupportServiceImpl supportServiceImpl;
    @Mock
    private UserRegistryRestClient userRegistryRestClient;
    @Mock
    private DashboardTenantSettings tenantSettings;
    private static final String SUPPORT_API_KEY = "testSupportApiKeyLongerThan256bitsToAllowHS256Encoding";
    private static final DashboardTenantSettings.SupportSettings SUPPORT_SETTINGS =
            new DashboardTenantSettings.SupportSettings(SUPPORT_API_KEY, "testReturnTo", "testZendeskOrganization");
    private static final EnumSet<User.Fields> USER_FIELD_LIST = EnumSet.of(name, familyName, fiscalCode);

    @BeforeEach
    public void setUp() {
        super.setUp();
    }

    @Test
    void sendRequest() throws IOException {

        when(tenantSettings.support()).thenReturn(SUPPORT_SETTINGS);
        ReflectionTestUtils.setField(supportServiceImpl, "actionUrl", "testActionUrl");

        SupportResponse expectation = new SupportResponse();
        expectation.setRedirectUrl("testReturnTo?product=productId&institution=institutionId");
        expectation.setActionUrl("testActionUrl");

        ClassPathResource resource = new ClassPathResource("json/SupportRequest.json");
        byte[] supportRequestStream = Files.readAllBytes(resource.getFile().toPath());
        SupportRequest supportRequest = new ObjectMapper().readValue(supportRequestStream, new TypeReference<>() {
        });
        supportRequest.setUserId(UUID.randomUUID().toString());

        ClassPathResource userResource = new ClassPathResource("json/User.json");
        byte[] userStream = Files.readAllBytes(userResource.getFile().toPath());
        User user = new ObjectMapper().readValue(userStream, new TypeReference<>() {
        });

        when(userRegistryRestClient.getUserByInternalId(UUID.fromString(supportRequest.getUserId()), USER_FIELD_LIST)).thenReturn(user);

        SupportResponse response = supportServiceImpl.sendRequest(supportRequest);

        Assertions.assertEquals(expectation.getRedirectUrl(), response.getRedirectUrl());
        Assertions.assertEquals(expectation.getActionUrl(), response.getActionUrl());
        Assertions.assertNotNull(response.getJwt());
        Mockito.verify(userRegistryRestClient, Mockito.times(1)).getUserByInternalId(UUID.fromString((supportRequest.getUserId())), USER_FIELD_LIST);
    }

    @Test
    void sendRequest_withData() throws IOException {

        when(tenantSettings.support()).thenReturn(SUPPORT_SETTINGS);
        ReflectionTestUtils.setField(supportServiceImpl, "actionUrl", "testActionUrl");

        SupportResponse expectation = new SupportResponse();
        expectation.setRedirectUrl("testReturnTo?product=productId&institution=institutionId&data=%7B%22logId%22%3A%20%22hello%20world%22%7D");
        expectation.setActionUrl("testActionUrl");

        ClassPathResource resource = new ClassPathResource("json/SupportRequest.json");
        byte[] supportRequestStream = Files.readAllBytes(resource.getFile().toPath());
        SupportRequest supportRequest = new ObjectMapper().readValue(supportRequestStream, new TypeReference<>() {
        });
        supportRequest.setUserId(UUID.randomUUID().toString());
        supportRequest.setData("%7B%22logId%22%3A%20%22hello%20world%22%7D");

        ClassPathResource userResource = new ClassPathResource("json/User.json");
        byte[] userStream = Files.readAllBytes(userResource.getFile().toPath());
        User user = new ObjectMapper().readValue(userStream, new TypeReference<>() {
        });

        when(userRegistryRestClient.getUserByInternalId(UUID.fromString(supportRequest.getUserId()), USER_FIELD_LIST)).thenReturn(user);

        SupportResponse response = supportServiceImpl.sendRequest(supportRequest);

        Assertions.assertEquals(expectation.getRedirectUrl(), response.getRedirectUrl());
        Assertions.assertEquals(expectation.getActionUrl(), response.getActionUrl());
        Assertions.assertNotNull(response.getJwt());
        Mockito.verify(userRegistryRestClient, Mockito.times(1)).getUserByInternalId(UUID.fromString((supportRequest.getUserId())), USER_FIELD_LIST);
    }

    @Test
    void sendRequest_withCategory() throws IOException {

        when(tenantSettings.support()).thenReturn(SUPPORT_SETTINGS);
        ReflectionTestUtils.setField(supportServiceImpl, "actionUrl", "testActionUrl");

        ClassPathResource resource = new ClassPathResource("json/SupportRequest.json");
        byte[] supportRequestStream = Files.readAllBytes(resource.getFile().toPath());
        SupportRequest supportRequest = new ObjectMapper().readValue(supportRequestStream, new TypeReference<>() {
        });
        supportRequest.setUserId(null);
        supportRequest.setCategory("contract-update");

        SupportResponse response = supportServiceImpl.sendRequest(supportRequest);

        Assertions.assertEquals("testReturnTo?product=productId&institution=institutionId&cat=contract-update", response.getRedirectUrl());
        Assertions.assertNotNull(response.getJwt());
    }

    @Test
    void sendRequest_withOnlyCategory() {

        when(tenantSettings.support()).thenReturn(SUPPORT_SETTINGS);
        ReflectionTestUtils.setField(supportServiceImpl, "actionUrl", "testActionUrl");

        SupportRequest supportRequest = new SupportRequest();
        supportRequest.setEmail("test@test.it");
        supportRequest.setCategory("contract-update");

        SupportResponse response = supportServiceImpl.sendRequest(supportRequest);

        Assertions.assertEquals("testReturnTo?cat=contract-update", response.getRedirectUrl());
        Mockito.verifyNoInteractions(userRegistryRestClient);
    }

    @Test
    void sendRequest_userIdNotFound() throws IOException {

        ClassPathResource resource = new ClassPathResource("json/SupportRequest.json");
        byte[] supportRequestStream = Files.readAllBytes(resource.getFile().toPath());
        SupportRequest supportRequest = new ObjectMapper().readValue(supportRequestStream, new TypeReference<>() {
        });
        supportRequest.setUserId(UUID.randomUUID().toString());

        when(userRegistryRestClient.getUserByInternalId(UUID.fromString(supportRequest.getUserId()), USER_FIELD_LIST)).thenThrow(ResourceNotFoundException.class);

        assertThrows(ResourceNotFoundException.class, () -> supportServiceImpl.sendRequest(supportRequest));
    }

    @Test
    void sendRequest_usesCurrentTenantSettings() {
        ReflectionTestUtils.setField(supportServiceImpl, "actionUrl", "testActionUrl");
        String pnpgApiKey = "pnpgSupportApiKeyLongerThan256bitsToAllowHS256Encoding";
        when(tenantSettings.support()).thenReturn(new DashboardTenantSettings.SupportSettings(
                pnpgApiKey, "https://send.assistenza.pagopa.it/hc/it/requests/new", "_users_hc_send"));
        SupportRequest supportRequest = new SupportRequest();
        supportRequest.setEmail("test@test.it");
        supportRequest.setProductId("prod-pn-pg");

        SupportResponse response = supportServiceImpl.sendRequest(supportRequest);

        Assertions.assertEquals("https://send.assistenza.pagopa.it/hc/it/requests/new?product=prod-pn-pg", response.getRedirectUrl());
        Claims claims = Jwts.parser().setSigningKey(pnpgApiKey.getBytes()).parseClaimsJws(response.getJwt()).getBody();
        Assertions.assertEquals("_users_hc_send", claims.get("organization"));
    }
}