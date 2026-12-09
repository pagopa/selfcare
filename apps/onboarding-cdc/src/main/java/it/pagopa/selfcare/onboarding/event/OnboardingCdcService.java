package it.pagopa.selfcare.onboarding.event;

import com.azure.data.tables.TableClient;
import com.azure.data.tables.models.TableEntity;
import com.azure.data.tables.models.TableServiceException;
import com.microsoft.applicationinsights.TelemetryClient;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.changestream.ChangeStreamDocument;
import com.mongodb.client.model.changestream.FullDocument;
import io.quarkus.mongodb.ChangeStreamOptions;
import io.quarkus.mongodb.reactive.ReactiveMongoClient;
import io.quarkus.mongodb.reactive.ReactiveMongoCollection;
import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.Startup;
import io.quarkus.runtime.configuration.ConfigUtils;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.event.constant.CdcStartAtConstant;
import it.pagopa.selfcare.onboarding.event.entity.Onboarding;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.extern.slf4j.Slf4j;
import org.bson.BsonDocument;
import org.bson.conversions.Bson;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.*;

import static com.mongodb.client.model.Projections.fields;
import static com.mongodb.client.model.Projections.include;
import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED;
import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.DELETED;
import static it.pagopa.selfcare.onboarding.common.OnboardingStatus.REQUEST;
import static java.util.Arrays.asList;

import it.pagopa.selfcare.onboarding.common.WorkflowType;

@Startup
@Slf4j
@ApplicationScoped
public class OnboardingCdcService {
    private static final String COLLECTION_NAME = "onboardings";
    private static final String OPERATION_NAME = "ONBOARDING-CDC-OnboardingsUpdate";
    private static final String EVENT_NAME = "ONBOARDING-CDC";
    private static final String ONBOARDING_FAILURE_MECTRICS = "OnboardingsUpdate_failures";
    private static final String ONBOARDING_SUCCESS_MECTRICS = "OnboardingsUpdate_successes";
    private static final String DOCUMENT_KEY = "documentKey";
    private static final String SUCCESS_FALSE = "FALSE";
    private final TelemetryClient telemetryClient;
    private final TableClient tableClient;
    private final String mongodbDatabase;
    private final ReactiveMongoClient mongoClient;
    private final NotificationService notificationService;
    private final RegistryIndexService registryIndexService;

    public OnboardingCdcService(ReactiveMongoClient mongoClient,
                                @ConfigProperty(name = "quarkus.mongodb.database") String mongodbDatabase,
                                TelemetryClient telemetryClient,
                                TableClient tableClient,
                                NotificationService notificationService,
                                RegistryIndexService registryIndexService) {
        this.mongoClient = mongoClient;
        this.mongodbDatabase = mongodbDatabase;
        this.telemetryClient = telemetryClient;
        this.tableClient = tableClient;
        this.notificationService = notificationService;
        this.registryIndexService = registryIndexService;
        telemetryClient.getContext().getOperation().setName(OPERATION_NAME);
        initOrderStream();
        initRegistryIndexStream();
    }

    private void initOrderStream() {
        log.info("Starting initOrderStream ... ");

        Bson match = Aggregates.match(Filters.and(
                Filters.in("operationType", asList("update", "replace", "insert")),
                Filters.in("fullDocument.status", Arrays.asList(COMPLETED.name(), DELETED.name()))));

        onboardingEvents(watch(match, CdcStartAtConstant.CDC_START_AT_ROW_KEY))
                .subscribe().with(
                        ignored -> { },
                        failure -> terminate("Error during subscribe collection", failure));

        log.info("Completed initOrderStream ... ");
    }

    private void initRegistryIndexStream() {
        log.info("Starting initRegistryIndexStream ... ");

        registryIndexEvents(watch(registryIndexMatch(), CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY))
                .subscribe().with(
                        ignored -> { },
                        failure -> terminate("Error during subscribe registry index collection", failure));

        log.info("Completed initRegistryIndexStream ... ");
    }

    /**
     * Events are processed one at a time and the resume token advances only after success. A failure
     * (including retries exhausted or Auth unavailable) terminates the stream without advancing the
     * checkpoint, so the failed event is reprocessed after restart.
     */
    Multi<Void> onboardingEvents(Multi<ChangeStreamDocument<Onboarding>> events) {
        return events.onItem().transformToUniAndConcatenate(this::consumerOnboardingEvent);
    }

    Multi<Void> registryIndexEvents(Multi<ChangeStreamDocument<Onboarding>> events) {
        return events.onItem().transformToUniAndConcatenate(this::consumerRegistryIndexEvent);
    }

    private Multi<ChangeStreamDocument<Onboarding>> watch(Bson match, String resumeTokenRowKey) {
        ChangeStreamOptions options = new ChangeStreamOptions()
                .fullDocument(FullDocument.UPDATE_LOOKUP);
        if (!ConfigUtils.getProfiles().contains("test")) {
            String resumeToken = readResumeToken(resumeTokenRowKey);
            if (Objects.nonNull(resumeToken))
                options = options.resumeAfter(BsonDocument.parse(resumeToken));
        }

        Bson project = Aggregates.project(fields(include("_id", "ns", DOCUMENT_KEY, "fullDocument")));
        return getCollection().watch(Arrays.asList(match, project), Onboarding.class, options);
    }

    String readResumeToken(String rowKey) {
        try {
            TableEntity cdcStartAtEntity = tableClient.getEntity(CdcStartAtConstant.CDC_START_AT_PARTITION_KEY, rowKey);
            if (Objects.nonNull(cdcStartAtEntity))
                return (String) cdcStartAtEntity.getProperty(CdcStartAtConstant.CDC_START_AT_PROPERTY);
        } catch (TableServiceException e) {
            log.warn("Table StartAt row {} not found, it is starting from now ...", rowKey);
        }
        return null;
    }

    private void terminate(String message, Throwable failure) {
        log.error("{}, exception: {} , message: {}", message, failure.toString(), failure.getMessage());
        constructMapAndTrackEvent(failure.getClass().toString(), SUCCESS_FALSE, ONBOARDING_FAILURE_MECTRICS);
        Quarkus.asyncExit();
    }

    private ReactiveMongoCollection<Onboarding> getCollection() {
        return mongoClient
                .getDatabase(mongodbDatabase)
                .getCollection(COLLECTION_NAME, Onboarding.class);
    }

    protected Uni<Void> consumerOnboardingEvent(ChangeStreamDocument<Onboarding> document) {
        assert document.getFullDocument() != null;
        assert document.getDocumentKey() != null;

        // This skips notifications for updates that only set `contractUpdateRequiredAt`,
        // preventing a contract-update flag change from being treated as a completed onboarding change.
        // The resume token is still saved so the CDC stream advances and does not reprocess the skipped event after restart.
        if (isContractUpdateFlagOnly(document.getFullDocument())) {
            log.info("Skipping contractUpdateRequired-only update for onboarding id {}", document.getFullDocument().getId());
            updateLastResumeToken(CdcStartAtConstant.CDC_START_AT_ROW_KEY, document.getResumeToken());
            return Uni.createFrom().voidItem();
        }

        log.info("Sending Onboarding notification having id {}", document.getFullDocument().getId());

        return Uni.createFrom().deferred(() -> notificationService.invokeNotificationApi(document.getFullDocument()))
                .onItem().invoke(result -> {
                    log.info("Onboarding notification having id: {} successfully sent", document.getDocumentKey().toJson());
                    updateLastResumeToken(CdcStartAtConstant.CDC_START_AT_ROW_KEY, document.getResumeToken());
                    constructMapAndTrackEvent(document.getDocumentKey().toJson(), "TRUE", ONBOARDING_SUCCESS_MECTRICS);
                })
                .onFailure().invoke(failure -> {
                    log.error("Error during send Onboarding notifiction having id: {} , message: {}", document.getDocumentKey().toJson(), failure.getMessage());
                    constructMapAndTrackEvent(document.getDocumentKey().toJson(), SUCCESS_FALSE, ONBOARDING_FAILURE_MECTRICS);
                })
                .replaceWithVoid();
    }

    protected Uni<Void> consumerRegistryIndexEvent(ChangeStreamDocument<Onboarding> document) {
        assert document.getFullDocument() != null;
        assert document.getDocumentKey() != null;

        log.info("Starting consumerRegistryIndexEvent for onboarding id {}", document.getFullDocument().getId());

        return Uni.createFrom().deferred(() -> registryIndexService.updateIndex(document.getFullDocument()))
                .onItem().invoke(result -> {
                    log.info("Registry index update for onboarding id: {} successfully sent", document.getDocumentKey().toJson());
                    updateLastResumeToken(CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY, document.getResumeToken());
                    constructMapAndTrackEvent(document.getDocumentKey().toJson(), "TRUE", ONBOARDING_SUCCESS_MECTRICS);
                })
                .onFailure().invoke(failure -> {
                    log.error("Error during registry index update for onboarding id: {} , message: {}", document.getDocumentKey().toJson(), failure.getMessage());
                    constructMapAndTrackEvent(document.getDocumentKey().toJson(), SUCCESS_FALSE, ONBOARDING_FAILURE_MECTRICS);
                })
                .replaceWithVoid();
    }

    static Bson registryIndexMatch() {
        return Aggregates.match(Filters.and(
                Filters.in("operationType", asList("update", "replace", "insert")),
                Filters.ne("fullDocument.status", REQUEST.name()),
                Filters.nin("fullDocument.workflowType", WorkflowType.USERS.name(), WorkflowType.CONTRACT_UPDATE.name())));
    }

    private boolean isContractUpdateFlagOnly(Onboarding onboarding) {
        return onboarding.getContractUpdateRequiredAt() != null
                && onboarding.getUpdatedAt() != null
                && !onboarding.getContractUpdateRequiredAt().isBefore(onboarding.getUpdatedAt());
    }

    private void updateLastResumeToken(String rowKey, BsonDocument resumeToken) {
        // Table CdCStartAt will be updated with the last resume token of the stream identified by rowKey
        Map<String, Object> properties = new HashMap<>();
        properties.put(CdcStartAtConstant.CDC_START_AT_PROPERTY, resumeToken.toJson());

        TableEntity tableEntity = new TableEntity(CdcStartAtConstant.CDC_START_AT_PARTITION_KEY, rowKey)
                .setProperties(properties);
        tableClient.upsertEntity(tableEntity);

    }

    private void constructMapAndTrackEvent(String documentKey, String success, String... metrics) {
        Map<String, String> propertiesMap = new HashMap<>();
        propertiesMap.put(DOCUMENT_KEY, documentKey);
        propertiesMap.put("success", success);

        Map<String, Double> metricsMap = new HashMap<>();
        Arrays.stream(metrics).forEach(metricName -> metricsMap.put(metricName, 1D));
        telemetryClient.trackEvent(EVENT_NAME, propertiesMap, metricsMap);
    }
}
