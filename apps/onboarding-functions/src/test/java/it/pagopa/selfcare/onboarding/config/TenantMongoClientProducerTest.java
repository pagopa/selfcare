package it.pagopa.selfcare.onboarding.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import io.quarkus.mongodb.runtime.MongoClientSupport;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantDefinition;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.enterprise.inject.Instance;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.codecs.ValueCodecProvider;
import org.bson.codecs.configuration.CodecProvider;
import org.bson.codecs.pojo.PropertyCodecProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantMongoClientProducerTest {

  private TenantRegistry registry;
  private MongoClientSupport mongoClientSupport;
  private Instance<CodecProvider> codecProviders;
  private Instance<PropertyCodecProvider> propertyCodecProviders;
  private final MongoClient arClient = mock(MongoClient.class);
  private final MongoClient pnpgClient = mock(MongoClient.class);
  private final Map<String, MongoClient> clientsByConnectionString =
      Map.of("mongodb://ar", arClient, "mongodb://pnpg", pnpgClient);

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    registry = mock(TenantRegistry.class);
    when(registry.supportedTenantIds()).thenReturn(new LinkedHashSet<>(List.of("AR", "PNPG")));
    when(registry.connectionString("AR")).thenReturn(Optional.of("mongodb://ar"));
    when(registry.connectionString("PNPG")).thenReturn(Optional.of("mongodb://pnpg"));
    when(registry.normalizeTenantId("AR")).thenReturn("AR");
    when(registry.normalizeTenantId("PNPG")).thenReturn("PNPG");
    when(registry.normalizeTenantId("XX")).thenReturn("XX");
    when(registry.resolve("PNPG"))
        .thenReturn(
            new TenantDefinition(
                new TenantDefinition.MongoDefinition("cosmos-pnpg", "pnpgDb", "ENV"), null));
    mongoClientSupport = mock(MongoClientSupport.class);
    codecProviders = iterableInstance(List.of());
    propertyCodecProviders = iterableInstance(List.of());
  }

  @Test
  void routesCallsToTheClientOfTheCurrentTenant() {
    TenantMongoClientProducer producer = initializedProducer();
    MongoClient proxy = producer.tenantAwareClient();
    MongoDatabase defaultDatabase = mock(MongoDatabase.class);
    MongoDatabase namedDatabase = mock(MongoDatabase.class);
    when(pnpgClient.getDatabase("pnpgDb")).thenReturn(defaultDatabase);
    when(pnpgClient.getDatabase("other")).thenReturn(namedDatabase);

    try (TenantContext.Scope ignored = TenantContext.open("PNPG")) {
      assertSame(defaultDatabase, proxy.getDatabase(""));
      assertSame(namedDatabase, proxy.getDatabase("other"));
    }
    verify(arClient, never()).getDatabase(any());
  }

  @Test
  void propagatesTheOriginalExceptionOfTheTenantClient() {
    TenantMongoClientProducer producer = initializedProducer();
    MongoClient proxy = producer.tenantAwareClient();
    when(arClient.getDatabase("broken")).thenThrow(new IllegalArgumentException("broken"));

    try (TenantContext.Scope ignored = TenantContext.open("AR")) {
      assertThrows(IllegalArgumentException.class, () -> proxy.getDatabase("broken"));
    }
  }

  @Test
  void failsWithoutTenant() {
    MongoClient proxy = initializedProducer().tenantAwareClient();

    assertThrows(IllegalArgumentException.class, () -> proxy.getDatabase("any"));
  }

  @Test
  void handlesObjectMethodsAndCloseWithoutTenant() {
    MongoClient proxy = initializedProducer().tenantAwareClient();

    proxy.close();
    assertEquals("TenantAwareMongoClient", proxy.toString());
    assertEquals(System.identityHashCode(proxy), proxy.hashCode());
    assertTrue(proxy.equals(proxy));
    assertFalse(proxy.equals(arClient));
    verify(arClient, never()).close();
  }

  @Test
  void rejectsUnsupportedTenant() {
    TenantMongoClientProducer producer = initializedProducer();

    assertSame(arClient, producer.clientForTenant("AR"));
    assertThrows(IllegalStateException.class, () -> producer.clientForTenant("XX"));
  }

  @Test
  void closesCreatedClientsWhenATenantHasNoConnectionString() {
    when(registry.connectionString("PNPG")).thenReturn(Optional.empty());
    TenantMongoClientProducer producer = producer();

    IllegalStateException failure =
        assertThrows(IllegalStateException.class, producer::initialize);
    assertTrue(failure.getMessage().contains("PNPG"));
    verify(arClient).close();
  }

  @Test
  void closesAllClientsOnShutdown() {
    TenantMongoClientProducer producer = initializedProducer();

    producer.closeClients();

    verify(arClient).close();
    verify(pnpgClient).close();
  }

  @Test
  void createsClientsWithCustomAndDiscriminatorCodecs() {
    codecProviders = iterableInstance(List.of(new ValueCodecProvider()));
    propertyCodecProviders = iterableInstance(List.of(mock(PropertyCodecProvider.class)));
    when(mongoClientSupport.getBsonDiscriminators())
        .thenReturn(List.of(Sample.class.getName(), "it.pagopa.Missing"));
    TenantMongoClientProducer producer =
        new TenantMongoClientProducer(
            registry, mongoClientSupport, codecProviders, propertyCodecProviders);

    MongoClient client = producer.createClient("mongodb://localhost:27017");
    try {
      assertNotNull(client);
    } finally {
      client.close();
    }
  }

  @Test
  void closeIsSafeBeforeInitialization() {
    TenantMongoClientProducer producer = producer();

    assertDoesNotThrow(producer::closeClients);
  }

  private TenantMongoClientProducer initializedProducer() {
    TenantMongoClientProducer producer = producer();
    producer.initialize();
    return producer;
  }

  private TenantMongoClientProducer producer() {
    return new TenantMongoClientProducer(
        registry, mongoClientSupport, codecProviders, propertyCodecProviders) {
      @Override
      MongoClient createClient(String connectionString) {
        return clientsByConnectionString.get(connectionString);
      }
    };
  }

  @SuppressWarnings("unchecked")
  private static <T> Instance<T> iterableInstance(List<T> values) {
    Instance<T> instance = mock(Instance.class);
    when(instance.iterator()).thenAnswer(invocation -> values.iterator());
    doCallRealMethod().when(instance).forEach(any());
    return instance;
  }

  public static class Sample {
    public String value;
  }
}
