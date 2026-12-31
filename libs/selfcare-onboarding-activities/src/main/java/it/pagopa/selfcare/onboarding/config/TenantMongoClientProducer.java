package it.pagopa.selfcare.onboarding.config;

import static org.bson.codecs.configuration.CodecRegistries.fromProviders;
import static org.bson.codecs.configuration.CodecRegistries.fromRegistries;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import io.quarkus.arc.Unremovable;
import io.quarkus.mongodb.runtime.MongoClientSupport;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.codecs.configuration.CodecProvider;
import org.bson.codecs.configuration.CodecRegistry;
import org.bson.codecs.pojo.ClassModel;
import org.bson.codecs.pojo.Conventions;
import org.bson.codecs.pojo.PojoCodecProvider;
import org.bson.codecs.pojo.PropertyCodecProvider;

/**
 * Blocking counterpart of {@code selfcare-sdk-tenant-mongodb} (reactive only): creates one Mongo
 * client per supported tenant from {@code <tenant>.mongo} of the tenant registry and replaces the
 * Panache default {@link MongoClient} with a proxy that routes every call to the client of the
 * tenant of the current execution ({@link TenantContext}). Calls without a tenant fail instead of
 * falling back to a default database. Do not set {@code @MongoEntity(clientName)}.
 */
@Singleton
@Unremovable
public class TenantMongoClientProducer {

  private final TenantRegistry tenantRegistry;
  private final MongoClientSupport mongoClientSupport;
  private final Instance<CodecProvider> codecProviders;
  private final Instance<PropertyCodecProvider> propertyCodecProviders;
  private Map<String, MongoClient> clients;

  @Inject
  public TenantMongoClientProducer(
      TenantRegistry tenantRegistry,
      MongoClientSupport mongoClientSupport,
      Instance<CodecProvider> codecProviders,
      Instance<PropertyCodecProvider> propertyCodecProviders) {
    this.tenantRegistry = tenantRegistry;
    this.mongoClientSupport = mongoClientSupport;
    this.codecProviders = codecProviders;
    this.propertyCodecProviders = propertyCodecProviders;
  }

  @PostConstruct
  void initialize() {
    Map<String, MongoClient> initializedClients = new HashMap<>();
    try {
      tenantRegistry
          .supportedTenantIds()
          .forEach(
              tenantId -> {
                String connectionString =
                    tenantRegistry
                        .connectionString(tenantId)
                        .orElseThrow(
                            () ->
                                new IllegalStateException(
                                    "Missing Mongo connection string for tenant " + tenantId));
                initializedClients.put(tenantId, createClient(connectionString));
              });
      clients = Map.copyOf(initializedClients);
    } catch (RuntimeException exception) {
      initializedClients.values().forEach(MongoClient::close);
      throw exception;
    }
  }

  MongoClient createClient(String connectionString) {
    return MongoClients.create(
        MongoClientSettings.builder()
            .applyConnectionString(new ConnectionString(connectionString))
            .codecRegistry(panacheCodecRegistry())
            .build());
  }

  /** Same codec setup as the Quarkus Mongo client, so Panache entities can be encoded. */
  private CodecRegistry panacheCodecRegistry() {
    List<CodecProvider> providers = new ArrayList<>();
    codecProviders.forEach(providers::add);

    PojoCodecProvider.Builder pojoCodecProviderBuilder =
        PojoCodecProvider.builder().automatic(true).conventions(Conventions.DEFAULT_CONVENTIONS);
    ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
    for (String bsonDiscriminator : mongoClientSupport.getBsonDiscriminators()) {
      try {
        pojoCodecProviderBuilder.register(
            ClassModel.builder(Class.forName(bsonDiscriminator, true, classLoader))
                .enableDiscriminator(true)
                .build());
      } catch (ClassNotFoundException ignored) {
        // Quarkus ignores missing discriminator classes as well.
      }
    }
    propertyCodecProviders.forEach(pojoCodecProviderBuilder::register);

    CodecRegistry defaultCodecRegistry = MongoClientSettings.getDefaultCodecRegistry();
    if (providers.isEmpty()) {
      return fromRegistries(defaultCodecRegistry, fromProviders(pojoCodecProviderBuilder.build()));
    }
    return fromRegistries(
        fromProviders(providers),
        defaultCodecRegistry,
        fromProviders(pojoCodecProviderBuilder.build()));
  }

  @PreDestroy
  void closeClients() {
    if (clients != null) {
      clients.values().forEach(MongoClient::close);
    }
  }

  /**
   * Panache resolves the default client with {@code Arc.instance(Default)}: {@link Alternative}
   * {@link Priority} wins over the Quarkus synthetic client.
   */
  @Produces
  @Alternative
  @Priority(1)
  @Singleton
  @Unremovable
  public MongoClient tenantAwareClient() {
    return (MongoClient)
        Proxy.newProxyInstance(
            MongoClient.class.getClassLoader(),
            new Class<?>[] {MongoClient.class},
            this::invokeOnTenantClient);
  }

  public MongoClient clientForTenant(String tenantId) {
    MongoClient client = clients.get(tenantRegistry.normalizeTenantId(tenantId));
    if (client == null) {
      throw new IllegalStateException("Unsupported tenant: " + tenantId);
    }
    return client;
  }

  private Object invokeOnTenantClient(Object proxy, Method method, Object[] arguments)
      throws Throwable {
    switch (method.getName()) {
      case "close":
        return null;
      case "toString":
        return "TenantAwareMongoClient";
      case "hashCode":
        return System.identityHashCode(proxy);
      case "equals":
        return proxy == arguments[0];
      default:
        break;
    }
    String tenantId = TenantContext.requiredTenant();
    MongoClient client = clientForTenant(tenantId);
    if ("getDatabase".equals(method.getName())
        && (arguments == null
            || arguments.length != 1
            || !(arguments[0] instanceof String name)
            || name.isBlank())) {
      return client.getDatabase(tenantRegistry.resolve(tenantId).mongo().database());
    }
    try {
      return method.invoke(client, arguments);
    } catch (InvocationTargetException exception) {
      throw exception.getCause();
    }
  }
}
