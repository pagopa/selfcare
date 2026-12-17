package it.pagopa.selfcare.mscore.config;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Configuration
@PropertySource("classpath:config/core-config.properties")
@ConfigurationProperties(prefix = "mscore")
@Data
@ToString
public class CoreConfig {

    private String logoPath;
    private String logoUrl;
    /** Tenant-specific overrides of {@link #logoUrl}; blank values fall back to it. */
    private Map<String, String> logoUrlByTenant = new HashMap<>();
    private List<String> destinationMails;
    private String institutionAlternativeEmail;
    private boolean sendEmailToInstitution;
    private boolean infoCamereEnable;
    private boolean enableSendDelegationMail;
    private boolean mailEnabled;
}
