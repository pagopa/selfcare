package it.pagopa.selfcare.registry.proxy.runner.service;

import it.pagopa.selfcare.registry.proxy.runner.client.AzureSearchRestClient;
import it.pagopa.selfcare.registry.proxy.runner.model.IpaInstitutionIndex;
import it.pagopa.selfcare.registry.proxy.runner.model.SearchServiceIndexRequest;
import it.pagopa.selfcare.registry.proxy.runner.model.SearchServiceIndexResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;

/**
 * Abstract base class for AI Search index writers. Provides common batch indexing logic and
 * update-date comparison.
 *
 * @param <T> the source entity type (from IPA open data)
 * @param <D> the index document type (for AI Search)
 */
@Slf4j
public abstract class AbstractIndexWriterService<T, D> implements IndexWriterService<T> {

  private static final int BATCH_SIZE = 1000;

  private final AzureSearchRestClient azureSearchRestClient;

  protected AbstractIndexWriterService(AzureSearchRestClient azureSearchRestClient) {
    this.azureSearchRestClient = azureSearchRestClient;
  }

  @Override
  public void index(List<T> items) {
    if (items.isEmpty()) {
      log.warn("[{}] No items to index, skipping", getEntityName());
      return;
    }

    Set<String> sourceIds =
        items.stream()
            .map(this::getId)
            .filter(id -> id != null && !id.isBlank())
            .collect(Collectors.toSet());

    // An unexpected source payload (e.g. an HTML error page) must not wipe the whole index
    if (sourceIds.isEmpty()) {
      log.warn("[{}] No items with a valid id, skipping", getEntityName());
      return;
    }

    Map<String, IpaInstitutionIndex> itemsIndexed = fetchAll();

    List<T> toIndex =
        items.stream()
            .filter(item -> getId(item) != null && !getId(item).isBlank())
            .filter(item -> needsUpdate(itemsIndexed.get(getId(item)), item))
            .toList();

    if (toIndex.isEmpty()) {
      log.info("[{}] No items to upsert, AI Search index is already up to date", getEntityName());
    } else {
      log.info("[{}] Indexing {} items (new or updated)", getEntityName(), toIndex.size());
      for (int i = 0; i < toIndex.size(); i += BATCH_SIZE) {
        List<D> batch =
            toIndex.subList(i, Math.min(i + BATCH_SIZE, toIndex.size())).stream()
                .map(toDocument())
                .toList();
        SearchServiceIndexRequest request = new SearchServiceIndexRequest();
        request.setValue(batch);
        azureSearchRestClient.index(getIndexName(), getApiVersion(), request);
        log.debug("[{}] Indexed batch of {} documents", getEntityName(), batch.size());
      }
    }

    // Delete documents that are no longer present in the source data
    List<String> toDelete =
        itemsIndexed.keySet().stream().filter(id -> !sourceIds.contains(id)).toList();

    if (!toDelete.isEmpty()) {
      log.info(
          "[{}] Deleting {} documents no longer present in source",
          getEntityName(),
          toDelete.size());
      for (int i = 0; i < toDelete.size(); i += BATCH_SIZE) {
        List<Map<String, Object>> batch =
            toDelete.subList(i, Math.min(i + BATCH_SIZE, toDelete.size())).stream()
                .map(
                    id -> {
                      Map<String, Object> doc = new HashMap<>();
                      doc.put("@search.action", "delete");
                      doc.put("id", id);
                      return doc;
                    })
                .toList();
        SearchServiceIndexRequest request = new SearchServiceIndexRequest();
        request.setValue(batch);
        azureSearchRestClient.index(getIndexName(), getApiVersion(), request);
        for (Map<String, Object> itemToDelete : batch) {
          log.debug("[{}] Deleted document with id '{}'", getEntityName(), itemToDelete.get("id"));
        }
        log.debug("[{}] Deleted batch of {} documents", getEntityName(), batch.size());
      }
    }
  }

  /**
   * Determines whether the item needs to be re-indexed: the document is new, its updateDate changed,
   * or its content changed even though the updateDate did not (e.g. IPA bulk updates of ISTAT codes
   * applied without changing Data_aggiornamento).
   */
  protected boolean needsUpdate(IpaInstitutionIndex indexed, T item) {
    if (indexed == null) {
      return true;
    }
    if (needsUpdate(indexed.getUpdateDate(), item)) {
      return true;
    }
    if (hasContentChanged(indexed, item)) {
      log.info(
          "[{}] Document '{}' changed with unchanged updateDate, it will be re-indexed",
          getEntityName(),
          getId(item));
      return true;
    }
    return false;
  }

  /**
   * Hook to detect content changes not reflected by the updateDate. The indexed document contains
   * only the fields returned by {@link #getSelectFields()}. Default: no content comparison.
   */
  protected boolean hasContentChanged(IpaInstitutionIndex indexed, T item) {
    return false;
  }

  /** Fields retrieved from the index for change detection. */
  protected String getSelectFields() {
    return "id,updateDate";
  }

  /**
   * Determines whether the item needs to be re-indexed by comparing the updateDate from the CSV
   * with the one stored in AI Search.
   */
  protected boolean needsUpdate(String currentUpdateDate, T item) {
    // String currentUpdateDate = fetchUpdateDate(getId(item));
    if (currentUpdateDate == null) {
      return true;
    }
    String csvUpdateDate = getUpdateDate(item);
    return csvUpdateDate == null
        || csvUpdateDate.isBlank()
        || !currentUpdateDate.equals(csvUpdateDate);
  }

  private String fetchUpdateDate(String id) {
    String filter = "id eq '" + id + "'";
    try {
      SearchServiceIndexResponse response =
          azureSearchRestClient.search(
              getIndexName(), getApiVersion(), "*", null, false, 1, 0, filter);

      if (response == null || response.getValue() == null || response.getValue().isEmpty()) {
        return null;
      }
      return response.getValue().get(0).getUpdateDate();
    } catch (Exception e) {
      log.error("[{}] Error fetching '{}' from AI Search index", getEntityName(), id, e);
      return null;
    }
  }

  private Map<String, IpaInstitutionIndex> fetchAll() {
    Map<String, IpaInstitutionIndex> result = new HashMap<>();
    int skip = 0;
    while (true) {
      try {
        SearchServiceIndexResponse response =
            azureSearchRestClient.search(
                getIndexName(),
                getApiVersion(),
                "*",
                getSelectFields(),
                true,
                BATCH_SIZE,
                skip,
                null);

        if (response == null || response.getValue() == null || response.getValue().isEmpty()) {
          break;
        }

        response
            .getValue()
            .forEach(
                doc -> {
                  if (doc.getId() != null) {
                    result.put(doc.getId(), doc);
                  }
                });
        if (response.getValue().size() < BATCH_SIZE) {
          break;
        }
      } catch (Exception e) {
        log.error("[{}] Error fetching from AI Search index", getEntityName(), e);
        break;
      }

      skip += BATCH_SIZE;
    }
    log.debug("Fetched {} IPA institution documents from AI Search index", result.size());
    return result;
  }

  /** Returns the unique ID of the entity. */
  protected abstract String getId(T item);

  /** Returns the update date of the entity (used for change detection). */
  protected abstract String getUpdateDate(T item);

  /** Maps the source entity to the AI Search index document. */
  protected abstract Function<T, D> toDocument();

  /** Returns the AI Search index name. */
  protected abstract String getIndexName();

  /** Returns the AI Search API version. */
  protected abstract String getApiVersion();

  /** Returns a human-readable entity name for logging. */
  protected abstract String getEntityName();
}
