package it.pagopa.selfcare.product.repository;

import com.mongodb.client.model.Filters;
import io.quarkus.mongodb.panache.common.MongoDatabaseResolver;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.tenant.TenantContext;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.bson.Document;

/**
 * Published definitions as native documents. A mapped entity would drop unknown fields without an
 * error, so the content always goes through the strict reader. There is no update on purpose: a
 * correction is a new version.
 */
@ApplicationScoped
@RequiredArgsConstructor(onConstructor_ = {@Inject})
public class WorkflowDefinitionRepository {

  static final String COLLECTION = "workflowDefinitions";
  static final String ID = "_id";
  static final String PUBLICATION = "publication";
  static final String PUBLISHED_AT = "publishedAt";
  static final String PUBLISHED_BY = "publishedBy";

  private final ReactiveMongoClient mongoClient;
  private final MongoDatabaseResolver databaseResolver;
  private final TenantContext tenantContext;

  /** Fails with a duplicate key error when the version already exists. */
  public Uni<Void> insert(WorkflowDefinition definition, String publishedBy) {
    Document document = new Document(ID, definition.documentId());
    document.putAll(Document.parse(WorkflowDefinitionJson.write(definition)));
    document.append(
        PUBLICATION,
        new Document(PUBLISHED_AT, Instant.now()).append(PUBLISHED_BY, publishedBy));
    return collection().insertOne(document).replaceWithVoid();
  }

  /** Returns null when the version does not exist. Never falls back to another version. */
  public Uni<WorkflowDefinition> findVersion(String definitionId, int definitionVersion) {
    String tenantId = tenantContext.requiredTenantId();
    return collection()
        .find(
            Filters.and(
                Filters.eq(
                    ID, WorkflowDefinition.documentId(tenantId, definitionId, definitionVersion)),
                Filters.eq("tenantId", tenantId)))
        .collect()
        .first()
        .onItem()
        .ifNotNull()
        .transform(WorkflowDefinitionRepository::toDefinition);
  }

  private static WorkflowDefinition toDefinition(Document document) {
    document.remove(ID);
    document.remove(PUBLICATION);
    return WorkflowDefinitionJson.read(document.toJson());
  }

  private ReactiveMongoCollection<Document> collection() {
    return mongoClient.getDatabase(databaseResolver.resolve()).getCollection(COLLECTION);
  }
}
