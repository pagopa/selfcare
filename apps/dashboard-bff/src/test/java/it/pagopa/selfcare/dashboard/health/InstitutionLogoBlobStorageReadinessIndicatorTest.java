package it.pagopa.selfcare.dashboard.health;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClient;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class InstitutionLogoBlobStorageReadinessIndicatorTest {

    private TenantBlobClientProvider blobClientProvider;
    private BlobContainerClient arContainer;
    private BlobContainerClient pnpgContainer;
    private InstitutionLogoBlobStorageReadinessIndicator indicator;

    @BeforeEach
    void setUp() {
        blobClientProvider = mock(TenantBlobClientProvider.class);
        TenantRegistry tenantRegistry = mock(TenantRegistry.class);
        when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
        arContainer = mockContainer("AR");
        pnpgContainer = mockContainer("PNPG");
        indicator = new InstitutionLogoBlobStorageReadinessIndicator(blobClientProvider, tenantRegistry);
    }

    @Test
    void returnsUpWhenEveryTenantLogoContainerIsReachable() {
        Health health = indicator.health();

        assertEquals(Status.UP, health.getStatus());
        assertEquals("blob-storage", health.getDetails().get("component"));
        assertEquals("institution-logos", health.getDetails().get("storageKey"));
        assertEquals(Set.of("AR", "PNPG"), health.getDetails().get("tenants"));
        assertTrue(health.getDetails().containsKey("latencyMs"));
        assertFalse(health.getDetails().containsKey("error"));
        verify(arContainer).getProperties();
        verify(pnpgContainer).getProperties();
    }

    @Test
    void returnsDownWhenOneTenantLogoContainerIsNotReachable() {
        doThrow(new RuntimeException("connection refused")).when(arContainer).getProperties();

        Health health = indicator.health();

        assertEquals(Status.DOWN, health.getStatus());
        assertTrue(health.getDetails().get("error").toString().contains("tenant AR"));
    }

    private BlobContainerClient mockContainer(String tenantId) {
        TenantBlobClient tenantBlobClient = mock(TenantBlobClient.class);
        BlobClient blobClient = mock(BlobClient.class);
        BlobContainerClient containerClient = mock(BlobContainerClient.class);
        when(blobClientProvider.clientFor(tenantId, "institution-logos")).thenReturn(tenantBlobClient);
        when(tenantBlobClient.blob(anyString())).thenReturn(blobClient);
        when(blobClient.getContainerClient()).thenReturn(containerClient);
        return containerClient;
    }
}
