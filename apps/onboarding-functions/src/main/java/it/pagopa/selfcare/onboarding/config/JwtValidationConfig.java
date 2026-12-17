package it.pagopa.selfcare.onboarding.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.util.Set;

/** Configuration used to authenticate requests received by HTTP-triggered functions. */
@ConfigMapping(prefix = "onboarding-functions.jwt.validation")
public interface JwtValidationConfig {

  /** Accepted values for the JWT {@code iss} claim. */
  @WithDefault("SPID,PAGOPA")
  Set<String> allowedIssuers();

  /**
   * When {@code true}, tokens without the {@code tenant_id} claim are rejected; otherwise they are
   * attributed to the {@code X-Tenant-Id} tenant, whose key verified their signature.
   */
  @WithDefault("false")
  boolean tenantClaimRequired();

  @WithDefault("Notification")
  Set<String> serviceAllowedOperations();

  @WithDefault("false")
  boolean serviceEnforce();

  /** Temporary compatibility with the static SPID token used by onboarding-cdc. */
  @WithDefault("true")
  boolean legacyServiceTokenEnabled();
}
