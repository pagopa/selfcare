package it.pagopa.selfcare.onboarding.service.impl;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoException;
import com.mongodb.MongoWriteException;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.context.TenantDataIsolation;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.DatabaseThrottledException;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.OnboardingRepositoryService;
import it.pagopa.selfcare.workflow.execution.WorkflowEngine;
import it.pagopa.selfcare.workflow.execution.WorkflowFields;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.bson.Document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@ApplicationScoped
@Slf4j
public class OnboardingRepositoryServiceImpl implements OnboardingRepositoryService {

    private static final int COSMOS_TOO_MANY_REQUESTS_CODE = 16500;
    private static final long DEFAULT_RETRY_AFTER_MS = 1000L;
    private static final Pattern RETRY_AFTER_MS = Pattern.compile("RetryAfterMs\\s*=\\s*(\\d+)");

    private static final String ID = "_id";
    private static final String STATUS = "status";
    private static final String UPDATED_AT = "updatedAt";
    private static final List<String> FINAL_STATUSES =
            List.of(
                    OnboardingStatus.COMPLETED.name(),
                    OnboardingStatus.REJECTED.name(),
                    OnboardingStatus.DELETED.name(),
                    OnboardingStatus.OVERRIDDEN.name());

    private final OnboardingRepository onboardingRepository;
    private final TenantDataIsolation tenantDataIsolation;

    @Inject
    public OnboardingRepositoryServiceImpl(
            OnboardingRepository onboardingRepository, TenantDataIsolation tenantDataIsolation) {
        this.onboardingRepository = onboardingRepository;
        this.tenantDataIsolation = tenantDataIsolation;
    }

    @Override
    public Optional<Onboarding> findById(String onboardingId) {
        log.debug("Finding onboarding by id: onboardingId={}", onboardingId);
        return onboardingRepository.findByIdOptional(onboardingId);
    }

    @Override
    public boolean insertIfAbsent(Onboarding onboarding) {
        try {
            onboardingRepository.persist(onboarding);
            return true;
        } catch (MongoWriteException e) {
            if (ErrorCategory.DUPLICATE_KEY.equals(e.getError().getCategory())) {
                log.info("Onboarding already exists: onboardingId={}", onboarding.getId());
                return false;
            }
            throw e;
        }
    }

    @Override
    public void updateExpiringDate(String onboardingId, LocalDateTime expiringDate, LocalDateTime updatedAt) {
        onboardingRepository.mongoCollection().updateOne(
                ownedByTenant(onboardingId),
                new Document("$set", new Document("expiringDate", expiringDate).append(UPDATED_AT, updatedAt)));
    }

    @Override
    public boolean updateStatus(
            String onboardingId, String expectedStatus, String status, LocalDateTime updatedAt) {
        log.debug(
                "Updating onboarding status: onboardingId={}, expectedStatus={}, status={}, updatedAt={}",
                onboardingId,
                expectedStatus,
                status,
                updatedAt);
        Document values = new Document(STATUS, status).append(UPDATED_AT, updatedAt);
        // A replay finds its own result. Writing it again would notify the completion twice.
        boolean applied =
                updateDurable(onboardingId, expectedStatus, values) || existsDurable(onboardingId, status);
        warnIfNotApplied(applied, onboardingId, status);
        return applied;
    }

    @Override
    public boolean updateStatusAndInstanceId(
            String onboardingId,
            String status,
            String instanceId,
            LocalDateTime updatedAt) {
        log.debug(
                "Updating onboarding status with instance: onboardingId={}, status={}, instanceId={}, updatedAt={}",
                onboardingId,
                status,
                instanceId,
                updatedAt);
        boolean applied = updateDurable(
                onboardingId,
                new Document("$nin", FINAL_STATUSES),
                new Document(STATUS, status)
                        .append("workflowInstanceId", instanceId)
                        .append(UPDATED_AT, updatedAt));
        warnIfNotApplied(applied, onboardingId, status);
        return applied;
    }

    private boolean updateDurable(String onboardingId, Object statusCondition, Document values) {
        return onboardingRepository.mongoCollection()
                .updateOne(ownedByDurable(onboardingId, statusCondition), new Document("$set", values))
                .getMatchedCount() > 0;
    }

    private boolean existsDurable(String onboardingId, String status) {
        return onboardingRepository.mongoCollection().countDocuments(ownedByDurable(onboardingId, status)) > 0;
    }

    private static void warnIfNotApplied(boolean applied, String onboardingId, String status) {
        if (!applied) {
            log.warn("Onboarding status not updated, the onboarding changed in the meantime: onboardingId={}, status={}",
                    onboardingId, status);
        }
    }

    private Document ownedByDurable(String onboardingId, Object statusCondition) {
        return ownedByTenant(onboardingId)
                .append(STATUS, statusCondition)
                .append(WorkflowFields.ENGINE,
                        new Document("$in", Arrays.asList(null, WorkflowEngine.DURABLE.name())));
    }

    private Document ownedByTenant(String onboardingId) {
        Document filter = new Document(ID, onboardingId);
        filter.putAll(tenantDataIsolation.tenantFilter());
        return filter;
    }

    @Override
    public long countByQuery(Document query) {
        log.debug("Counting onboardings by query");
        return onboardingRepository.find(query).count();
    }

    @Override
    public Map<String, Long> countByProduct(Document query) {
        log.debug("Counting onboardings by product");
        List<Document> pipeline =
                List.of(
                        new Document("$match", query),
                        new Document("$group", new Document("_id", "$productId").append("count", new Document("$sum", 1))));
        Map<String, Long> counts = new HashMap<>();
        try {
            List<Document> groups =
                    onboardingRepository.mongoCollection().aggregate(pipeline, Document.class).into(new ArrayList<>());
            for (Document group : groups) {
                if (group.getString("_id") != null) {
                    counts.put(group.getString("_id"), ((Number) group.get("count")).longValue());
                }
            }
        } catch (MongoException e) {
            if (isThrottled(e)) {
                throw new DatabaseThrottledException("Database is throttling requests", retryAfterMs(e), e);
            }
            throw e;
        }
        return counts;
    }

    private static boolean isThrottled(MongoException e) {
        return e.getCode() == COSMOS_TOO_MANY_REQUESTS_CODE
                || (e.getMessage() != null && e.getMessage().contains("TooManyRequests"));
    }

    private static long retryAfterMs(MongoException e) {
        Matcher matcher = RETRY_AFTER_MS.matcher(String.valueOf(e.getMessage()));
        return matcher.find() ? Long.parseLong(matcher.group(1)) : DEFAULT_RETRY_AFTER_MS;
    }

    @Override
    public List<Onboarding> findByQueryPaged(Document query, int page, int pageSize) {
        log.debug("Finding onboardings by query paged: page={}, pageSize={}", page, pageSize);
        return onboardingRepository.find(query).page(page, pageSize).list();
    }

    @Override
    public List<Onboarding> findByFilters(
            String taxCode,
            String subunitCode,
            String origin,
            String originId,
            String productId) {
        log.debug("Finding onboardings by filters: taxCode={}, subunitCode={}, origin={}, originId={}, productId={}", taxCode, subunitCode, origin, originId, productId);
        return onboardingRepository.findByFilters(taxCode, subunitCode, origin, originId, productId);
    }

    @Override
    public List<Onboarding> findByOnboardingUsers(String institutionId, String productId) {
        log.debug("Finding onboarding users: institutionId={}, productId={}", institutionId, productId);
        return onboardingRepository.findByOnboardingUsers(institutionId, productId);
    }

    @Override
    public List<Onboarding> findByQuery(Document query) {
        log.debug("Finding onboardings by query");
        return onboardingRepository.find(query).list();
    }

    @Override
    public void closeByQuery(Document query, String status, LocalDateTime updatedAt) {
        log.debug("Closing onboardings by query: status={}, updatedAt={}", status, updatedAt);
        Document filter = new Document(query);
        filter.putAll(tenantDataIsolation.tenantFilter());
        onboardingRepository.mongoCollection().updateMany(filter,
                new Document("$set", new Document(STATUS, status).append(UPDATED_AT, updatedAt))
                        .append("$inc", new Document(WorkflowFields.REVISION, 1L))
                        .append("$unset", new Document(WorkflowFields.PENDING_COMMAND, "")));
    }

    @Override
    public void setContractUpdateRequired(List<String> onboardingIds, LocalDateTime requiredAt) {
        log.debug("Setting contract update required: onboardingIds={}", onboardingIds);
        onboardingRepository.mongoCollection().updateMany(
                new Document("_id", new Document("$in", onboardingIds)),
                new Document("$set", new Document("contractUpdateRequired", true)
                        .append("contractUpdateRequiredAt", requiredAt)));
    }
}
