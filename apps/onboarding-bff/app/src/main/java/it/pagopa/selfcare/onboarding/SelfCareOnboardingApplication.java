package it.pagopa.selfcare.onboarding;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import it.pagopa.selfcare.commons.tenant.TenantConfiguration;

@SpringBootApplication(scanBasePackages = "it.pagopa.selfcare")
@Import(TenantConfiguration.class)
public class SelfCareOnboardingApplication {

    public static void main(String[] args) {
        SpringApplication.run(SelfCareOnboardingApplication.class, args);
    }

}
