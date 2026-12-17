package it.pagopa.selfcare.mscore.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

import java.util.HashSet;
import java.util.Set;

@Data
@Configuration
@PropertySource("classpath:config/core-config.properties")
@ConfigurationProperties(prefix = "mscore.institution-send-mail.scheduler")
public class InstitutionSendMailConfig {

    String epochDatePecNotification;
    Boolean pecNotificationDisabled;
    /** Tenants for which PEC notifications are disabled, in addition to the global flag. */
    Set<String> pecNotificationDisabledTenants = new HashSet<>();
    Integer pecNotificationFrequency;

}
