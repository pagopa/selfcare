package it.pagopa.selfcare.dashboard.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import it.pagopa.selfcare.commons.base.logging.LogUtils;
import it.pagopa.selfcare.dashboard.client.UserRegistryRestClient;
import it.pagopa.selfcare.dashboard.exception.ResourceNotFoundException;
import it.pagopa.selfcare.dashboard.exception.SupportException;
import it.pagopa.selfcare.dashboard.model.support.SupportRequest;
import it.pagopa.selfcare.dashboard.model.support.SupportResponse;
import it.pagopa.selfcare.dashboard.model.support.UserField;
import it.pagopa.selfcare.dashboard.model.user.User;
import it.pagopa.selfcare.dashboard.tenant.DashboardTenantSettings;
import it.pagopa.selfcare.dashboard.tenant.DashboardTenantSettings.SupportSettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.EnumSet;
import java.util.Objects;
import java.util.UUID;

import static it.pagopa.selfcare.dashboard.model.user.User.Fields.*;

@Slf4j
@Service
public class SupportServiceImpl implements SupportService {

    private final String actionUrl;
    private final DashboardTenantSettings tenantSettings;
    private final UserRegistryRestClient userRegistryRestClient;
    private static final EnumSet<User.Fields> USER_FIELD_LIST = EnumSet.of(name, familyName, fiscalCode);

    public SupportServiceImpl(@Value("${support.api.zendesk.actionUri}") String redirectUrl,
                              DashboardTenantSettings tenantSettings,
                              UserRegistryRestClient userRegistryRestClient) {
        this.actionUrl = redirectUrl;
        this.tenantSettings = tenantSettings;
        this.userRegistryRestClient = userRegistryRestClient;
    }

    @Override
    public SupportResponse sendRequest(SupportRequest supportRequest) {

        log.trace("sendRequest start");
        log.debug("sendRequest request = {}", supportRequest);

        if(StringUtils.hasText(supportRequest.getUserId())) {
            try {
                log.trace("getUserByInternalId start");
                log.debug(LogUtils.CONFIDENTIAL_MARKER, "getUserByInternalId userId = {}", (supportRequest.getUserId()));
                Assert.hasText((supportRequest.getUserId()), "A userId is required");
                Assert.notEmpty(USER_FIELD_LIST, "At least one user fields is required");
                User user = userRegistryRestClient.getUserByInternalId(UUID.fromString((supportRequest.getUserId())), USER_FIELD_LIST);
                log.debug(LogUtils.CONFIDENTIAL_MARKER, "getUserByInternalId result = {}", user);
                log.trace("getUserByInternalId end");
                supportRequest.setName(user.getName().getValue().concat(" " + user.getFamilyName().getValue()));
                supportRequest.setUserFields(UserField.builder().aux_data(user.getFiscalCode()).build());
            } catch (Exception e) {
                throw new ResourceNotFoundException("User with id " + supportRequest.getUserId() + " not found");
            }
        }

        //Retrieve parameters for submitting form
        final SupportSettings settings = tenantSettings.support();
        final String redirectUrl = getRedirectUrl(supportRequest, settings.redirectUri());
        final String jwtString = getJWTString(supportRequest, settings);

        log.trace("sendRequest end");

        return SupportResponse.builder()
                .jwt(jwtString)
                .redirectUrl(redirectUrl)
                .actionUrl(actionUrl)
                .build();
    }

    private String getJWTString(SupportRequest supportRequest, SupportSettings settings) {
        String jwtString;
        try {
            jwtString = Jwts.builder()
                    .setIssuedAt(new Date())
                    .setId(UUID.randomUUID().toString())
                    .claim("name", supportRequest.getName())
                    .claim("email", supportRequest.getEmail())
                    .claim("organization", settings.organization())
                    .claim("user_fields", supportRequest.getUserFields())
                    .signWith(SignatureAlgorithm.HS256, settings.apiKey().getBytes())
                    .compact();
        } catch(Exception e) {
            log.error("Impossible to sign zendesk jwt. Error: {}", e.getMessage(), e);
            throw new SupportException(e.getMessage());
        }
        return jwtString;
    }

    private String getRedirectUrl(SupportRequest supportRequest, String returnTo) {
        StringBuilder urlBuilder = new StringBuilder(returnTo);
        if(Objects.nonNull(supportRequest.getProductId())) {
            urlBuilder.append("?product=").append(supportRequest.getProductId());
        }
        if(Objects.nonNull(supportRequest.getInstitutionId())) {
            urlBuilder.append(urlBuilder.indexOf("?") != -1 ?
                    "&institution=" + supportRequest.getInstitutionId()
                    : "?institution=" + supportRequest.getInstitutionId());
        }
        if(Objects.nonNull(supportRequest.getData())) {
            urlBuilder.append(urlBuilder.indexOf("?") != -1 ?
                    "&data=" + supportRequest.getData()
                    : "?data=" + supportRequest.getData());
        }
        if(Objects.nonNull(supportRequest.getCategory())) {
            urlBuilder.append(urlBuilder.indexOf("?") != -1 ? "&cat=" : "?cat=")
                    .append(java.net.URLEncoder.encode(supportRequest.getCategory(),
                            java.nio.charset.StandardCharsets.UTF_8));
        }
        return urlBuilder.toString();
    }
}
