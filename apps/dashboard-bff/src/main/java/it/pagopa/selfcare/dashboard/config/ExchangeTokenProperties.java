package it.pagopa.selfcare.dashboard.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "jwt.exchange")
public class ExchangeTokenProperties {
    private String duration;
}
