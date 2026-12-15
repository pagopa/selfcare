package it.pagopa.selfcare.onboarding.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantDefinition;
import it.pagopa.selfcare.tenant.TenantRegistry;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantMongoDatabaseResolverTest {

  @Test
  void resolvesTheDatabaseOfTheCurrentTenant() {
    TenantRegistry registry = mock(TenantRegistry.class);
    when(registry.resolve("PNPG"))
        .thenReturn(
            new TenantDefinition(
                new TenantDefinition.MongoDefinition("cosmos-pnpg", "pnpgDb", "ENV"), null));
    TenantMongoDatabaseResolver resolver = new TenantMongoDatabaseResolver(registry);

    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      assertEquals("pnpgDb", resolver.resolve());
    }
  }

  @Test
  void failsWithoutTenant() {
    TenantMongoDatabaseResolver resolver =
        new TenantMongoDatabaseResolver(mock(TenantRegistry.class));

    assertThrows(IllegalArgumentException.class, resolver::resolve);
  }
}
