package it.pagopa.selfcare.onboarding.worker.execution;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import it.pagopa.selfcare.onboarding.config.TenantMongoClientProducer;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.tenant.TenantRegistry;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.codecs.configuration.CodecRegistry;

/** Raw access to the collections of the current tenant. */
@ApplicationScoped
@RequiredArgsConstructor
public class TenantCollections {

  private final TenantMongoClientProducer clients;
  private final TenantRegistry tenantRegistry;

  public MongoCollection<Document> executions() {
    return collection(WorkflowFields.EXECUTIONS);
  }

  public MongoCollection<Document> onboardings() {
    return collection(WorkflowFields.ONBOARDINGS);
  }

  /** Encodes the entities exactly as Panache does. */
  CodecRegistry codecRegistry() {
    return onboardings().getCodecRegistry();
  }

  private MongoCollection<Document> collection(String name) {
    String tenantId = TenantContext.requiredTenant();
    MongoClient client = clients.clientForTenant(tenantId);
    return client
        .getDatabase(tenantRegistry.resolve(tenantId).mongo().database())
        .getCollection(name);
  }
}
