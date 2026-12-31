package it.pagopa.selfcare.onboarding.config;

import io.quarkus.mongodb.panache.common.MongoDatabaseResolver;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Selects the Panache database from {@code <tenant>.mongo.database} of the tenant registry for the
 * tenant of the current execution, instead of the global {@code quarkus.mongodb.database}.
 */
@ApplicationScoped
public class TenantMongoDatabaseResolver implements MongoDatabaseResolver {

  private final TenantRegistry tenantRegistry;

  public TenantMongoDatabaseResolver(TenantRegistry tenantRegistry) {
    this.tenantRegistry = tenantRegistry;
  }

  @Override
  public String resolve() {
    return tenantRegistry.resolve(TenantContext.requiredTenant()).mongo().database();
  }
}
