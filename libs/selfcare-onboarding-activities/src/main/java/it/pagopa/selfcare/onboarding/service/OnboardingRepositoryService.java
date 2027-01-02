package it.pagopa.selfcare.onboarding.service;

import it.pagopa.selfcare.onboarding.entity.Onboarding;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;

public interface OnboardingRepositoryService {
  Optional<Onboarding> findById(String onboardingId);

  /**
   * Inserts the onboarding unless one with the same ID exists.
   *
   * @return false if it already existed: the stored document is left unchanged
   */
  boolean insertIfAbsent(Onboarding onboarding);

  /** Writes only the expiry fields: a whole-entity update could undo a concurrent change. */
  void updateExpiringDate(String onboardingId, LocalDateTime expiringDate, LocalDateTime updatedAt);

  /**
   * Status written by a Durable transition. It applies only if the onboarding belongs to the
   * current tenant and to the Function, and is still in the status the transition started from (or
   * already in the new one, when the orchestrator is replayed).
   *
   * @return false if the onboarding changed in the meantime: nothing is written
   */
  boolean updateStatus(
    String onboardingId, String expectedStatus, String status, LocalDateTime updatedAt);

  /**
   * Status written when a Durable orchestration fails. It never replaces a final status and applies
   * only to an onboarding of the current tenant owned by the Function.
   *
   * @return false if nothing was written
   */
  boolean updateStatusAndInstanceId(
    String onboardingId,
    String status,
    String instanceId,
    LocalDateTime updatedAt);

  long countByQuery(Document query);

  /**
   * Counts the onboardings matching the query grouped by productId with a single aggregation.
   *
   * @throws it.pagopa.selfcare.onboarding.exception.DatabaseThrottledException if the database is throttling requests (HTTP 429 equivalent)
   */
  Map<String, Long> countByProduct(Document query);

  List<Onboarding> findByQueryPaged(Document query, int page, int pageSize);

  List<Onboarding> findByFilters(
    String taxCode,
    String subunitCode,
    String origin,
    String originId,
    String productId);

  List<Onboarding> findByOnboardingUsers(String institutionId, String productId);

  List<Onboarding> findByQuery(Document query);

  /**
   * Closes onboardings other than the one being processed. They may belong to either engine, so the
   * same atomic update also cancels their pending work: a worker already processing one of them then
   * fails its commit condition.
   *
   * @param query business keys and expected statuses. The tenant is added here
   */
  void closeByQuery(Document query, String status, LocalDateTime updatedAt);

  /** Sets the contract update flag without touching updatedAt, so that onboarding-cdc skips the event. */
  void setContractUpdateRequired(List<String> onboardingIds, LocalDateTime requiredAt);
}
