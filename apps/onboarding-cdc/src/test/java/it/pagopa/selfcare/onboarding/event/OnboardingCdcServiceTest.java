package it.pagopa.selfcare.onboarding.event;

import com.azure.data.tables.TableClient;
import com.azure.data.tables.models.TableEntity;
import com.azure.data.tables.models.TableServiceException;
import com.microsoft.applicationinsights.TelemetryClient;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.model.changestream.ChangeStreamDocument;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.mongodb.MongoTestResource;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.AssertSubscriber;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.event.constant.CdcStartAtConstant;
import it.pagopa.selfcare.onboarding.event.entity.Onboarding;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import org.bson.BsonDocument;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openapi.quarkus.onboarding_functions_json.model.OrchestrationResponse;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@QuarkusTest
@QuarkusTestResource(value = MongoTestResource.class, restrictToAnnotatedClass = true)
class OnboardingCdcServiceTest {

    @InjectMock
    private NotificationService notificationService;

    @InjectMock
    private RegistryIndexService registryIndexService;

    @InjectMock
    private TelemetryClient telemetryClient;

    @InjectMock
    private TableClient tableClient;

    @Inject
    private OnboardingCdcService onboardingCdcService;

    @Test
    @DisplayName("Should consume onboarding event successfully")
    void consumerOnboardingEventShouldHandleSuccess() {
        // given
        ChangeStreamDocument<Onboarding> document = mockChangeStreamDocument("test-id");
        when(notificationService.invokeNotificationApi(any(Onboarding.class)))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        // when
        onboardingCdcService.consumerOnboardingEvent(document).await().indefinitely();

        // then
        verify(notificationService, times(1)).invokeNotificationApi(any(Onboarding.class));
        assertEquals(List.of(CdcStartAtConstant.CDC_START_AT_ROW_KEY), savedResumeTokenRowKeys());
        verify(telemetryClient, times(1)).trackEvent(any(), any(), any());
    }

    @Test
    @DisplayName("Should propagate onboarding event failure without saving the resume token")
    void consumerOnboardingEventShouldHandleFailure() {
        // given
        ChangeStreamDocument<Onboarding> document = mockChangeStreamDocument("test-id");
        when(notificationService.invokeNotificationApi(any(Onboarding.class)))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("error")));

        // when
        Uni<Void> result = onboardingCdcService.consumerOnboardingEvent(document);

        // then
        assertThrows(RuntimeException.class, () -> result.await().indefinitely());
        verify(tableClient, never()).upsertEntity(any());
        verify(telemetryClient, times(1)).trackEvent(any(), any(), any());
    }

    @Test
    @DisplayName("Should stop the notification stream at the first failed event without advancing the checkpoint")
    void onboardingEventsShouldNotAdvanceCheckpointPastAFailedEvent() {
        // given
        ChangeStreamDocument<Onboarding> first = mockChangeStreamDocument("first");
        ChangeStreamDocument<Onboarding> failed = mockChangeStreamDocument("failed");
        ChangeStreamDocument<Onboarding> next = mockChangeStreamDocument("next");
        when(notificationService.invokeNotificationApi(any(Onboarding.class))).thenAnswer(invocation ->
                "failed".equals(invocation.<Onboarding>getArgument(0).getId())
                        ? Uni.createFrom().failure(new IllegalStateException("M2M token endpoint returned HTTP 503"))
                        : Uni.createFrom().item(new OrchestrationResponse()));

        // when
        AssertSubscriber<Void> subscriber = onboardingCdcService
                .onboardingEvents(Multi.createFrom().items(first, failed, next))
                .subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE));

        // then
        subscriber.awaitFailure().assertFailedWith(IllegalStateException.class);
        ArgumentCaptor<TableEntity> saved = ArgumentCaptor.forClass(TableEntity.class);
        verify(tableClient, times(1)).upsertEntity(saved.capture());
        assertEquals("{\"token\": \"first\"}", saved.getValue().getProperty(CdcStartAtConstant.CDC_START_AT_PROPERTY));
        verify(notificationService, times(2)).invokeNotificationApi(any(Onboarding.class));
    }

    @Test
    @DisplayName("Should skip notification when only contract update flag changes")
    void consumerOnboardingEventShouldSkipContractUpdateFlagOnlyChange() {
        LocalDateTime updatedAt = LocalDateTime.of(2026, 10, 1, 10, 0);
        ChangeStreamDocument<Onboarding> campaignUpdate = mockChangeStreamDocument("test-id");
        campaignUpdate.getFullDocument().setUpdatedAt(updatedAt);
        campaignUpdate.getFullDocument().setContractUpdateRequired(true);
        campaignUpdate.getFullDocument().setContractUpdateRequiredAt(updatedAt.plusDays(1));
        ChangeStreamDocument<Onboarding> resetUpdate = mockChangeStreamDocument("test-id");
        resetUpdate.getFullDocument().setUpdatedAt(updatedAt);
        resetUpdate.getFullDocument().setContractUpdateRequired(false);
        resetUpdate.getFullDocument().setContractUpdateRequiredAt(updatedAt.plusDays(2));

        onboardingCdcService.onboardingEvents(Multi.createFrom().items(campaignUpdate, resetUpdate))
                .collect().asList().await().indefinitely();

        verify(notificationService, never()).invokeNotificationApi(any(Onboarding.class));
        verify(tableClient, times(2)).upsertEntity(any());
        verify(telemetryClient, never()).trackEvent(any(), any(), any());
    }

    @Test
    @DisplayName("Should notify when onboarding is deleted after a contract flag update")
    void consumerOnboardingEventShouldNotifyDeletedOnboardingAfterFlagUpdate() {
        ChangeStreamDocument<Onboarding> document = mockChangeStreamDocument("test-id");
        LocalDateTime flagAt = LocalDateTime.of(2026, 10, 1, 10, 0);
        document.getFullDocument().setStatus(OnboardingStatus.DELETED);
        document.getFullDocument().setContractUpdateRequiredAt(flagAt);
        document.getFullDocument().setUpdatedAt(flagAt.plusDays(1));
        when(notificationService.invokeNotificationApi(any(Onboarding.class)))
                .thenReturn(Uni.createFrom().item(new OrchestrationResponse()));

        onboardingCdcService.consumerOnboardingEvent(document).await().indefinitely();

        verify(notificationService, times(1)).invokeNotificationApi(any(Onboarding.class));
        verify(tableClient, times(1)).upsertEntity(any());
    }

    @Test
    @DisplayName("Registry index stream excludes USERS and CONTRACT_UPDATE workflows")
    void registryIndexMatchExcludesUsersAndContractUpdate() {
        Bson filter = OnboardingCdcService.registryIndexMatch();
        String renderedFilter = filter.toBsonDocument(BsonDocument.class, MongoClientSettings.getDefaultCodecRegistry()).toJson();

        assertTrue(renderedFilter.contains("\"$nin\""));
        assertTrue(renderedFilter.contains("\"USERS\""));
        assertTrue(renderedFilter.contains("\"CONTRACT_UPDATE\""));
    }

    @Test
    @DisplayName("Should consume registry index event and save its dedicated resume token")
    void consumerRegistryIndexEventShouldHandleSuccess() {
        // given
        ChangeStreamDocument<Onboarding> document = mockChangeStreamDocument("test-id");
        when(registryIndexService.updateIndex(any(Onboarding.class)))
                .thenReturn(Uni.createFrom().item(Response.noContent().build()));

        // when
        onboardingCdcService.consumerRegistryIndexEvent(document).await().indefinitely();

        // then
        verify(registryIndexService, times(1)).updateIndex(any(Onboarding.class));
        assertEquals(List.of(CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY), savedResumeTokenRowKeys());
        verify(telemetryClient, times(1)).trackEvent(any(), any(), any());
    }

    @Test
    @DisplayName("Should stop the registry index stream at the first failed event without advancing the checkpoint")
    void registryIndexEventsShouldNotAdvanceCheckpointPastAFailedEvent() {
        // given
        ChangeStreamDocument<Onboarding> failed = mockChangeStreamDocument("failed");
        ChangeStreamDocument<Onboarding> next = mockChangeStreamDocument("next");
        when(registryIndexService.updateIndex(any(Onboarding.class)))
                .thenReturn(Uni.createFrom().failure(new RuntimeException("error")));

        // when
        AssertSubscriber<Void> subscriber = onboardingCdcService
                .registryIndexEvents(Multi.createFrom().items(failed, next))
                .subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE));

        // then
        subscriber.awaitFailure().assertFailedWith(RuntimeException.class);
        verify(registryIndexService, times(1)).updateIndex(any(Onboarding.class));
        verify(tableClient, never()).upsertEntity(any());
        verify(telemetryClient, times(1)).trackEvent(any(), any(), any());
    }

    @Test
    @DisplayName("Registry index stream resumes from its own resume token row")
    void readResumeTokenUsesTheStreamRow() {
        TableEntity entity = new TableEntity(CdcStartAtConstant.CDC_START_AT_PARTITION_KEY,
                CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY)
                .setProperties(Map.of(CdcStartAtConstant.CDC_START_AT_PROPERTY, "{\"token\": \"registry\"}"));
        when(tableClient.getEntity(CdcStartAtConstant.CDC_START_AT_PARTITION_KEY,
                CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY)).thenReturn(entity);

        assertEquals("{\"token\": \"registry\"}",
                onboardingCdcService.readResumeToken(CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY));
    }

    @Test
    @DisplayName("Missing resume token row starts the stream from now")
    void readResumeTokenReturnsNullWhenRowIsMissing() {
        when(tableClient.getEntity(any(), any())).thenThrow(mock(TableServiceException.class));

        assertNull(onboardingCdcService.readResumeToken(CdcStartAtConstant.CDC_REGISTRY_INDEX_START_AT_ROW_KEY));
    }

    private List<String> savedResumeTokenRowKeys() {
        ArgumentCaptor<TableEntity> saved = ArgumentCaptor.forClass(TableEntity.class);
        verify(tableClient, atLeast(0)).upsertEntity(saved.capture());
        return saved.getAllValues().stream().map(TableEntity::getRowKey).toList();
    }

    private ChangeStreamDocument<Onboarding> mockChangeStreamDocument(String id) {
        Onboarding onboarding = new Onboarding();
        onboarding.id = id;
        onboarding.setStatus(OnboardingStatus.COMPLETED);
        onboarding.setUpdatedAt(LocalDateTime.now());

        ChangeStreamDocument<Onboarding> document = mock(ChangeStreamDocument.class);
        when(document.getFullDocument()).thenReturn(onboarding);
        when(document.getDocumentKey()).thenReturn(BsonDocument.parse("{\"_id\": \"" + id + "\"}"));
        when(document.getResumeToken()).thenReturn(BsonDocument.parse("{\"token\": \"" + id + "\"}"));
        return document;
    }
}