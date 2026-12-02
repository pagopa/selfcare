package it.pagopa.selfcare.dashboard.health;

import com.azure.storage.blob.BlobClient;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClient;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.dashboard.config.DashboardConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ProductBlobStorageReadinessIndicatorTest {

    private TenantBlobClientProvider blobClientProvider;
    private BlobClient arBlob;
    private BlobClient pnpgBlob;
    private ProductBlobStorageReadinessIndicator indicator;

    @BeforeEach
    void setUp() {
        blobClientProvider = mock(TenantBlobClientProvider.class);
        TenantRegistry tenantRegistry = mock(TenantRegistry.class);
        when(tenantRegistry.supportedTenantIds()).thenReturn(Set.of("AR", "PNPG"));
        arBlob = mockBlob("AR");
        pnpgBlob = mockBlob("PNPG");
        DashboardConfig.BlobStorage blobStorage = new DashboardConfig.BlobStorage();
        blobStorage.setFilepathProduct("products.json");
        DashboardConfig dashboardConfig = new DashboardConfig();
        dashboardConfig.setBlobStorage(blobStorage);
        indicator = new ProductBlobStorageReadinessIndicator(blobClientProvider, tenantRegistry, dashboardConfig);
    }

    @Test
    void returnsUpWhenEveryTenantCatalogIsReadable() {
        Health health = indicator.health();

        assertEquals(Status.UP, health.getStatus());
        assertEquals("blob-storage", health.getDetails().get("component"));
        assertEquals("products.json", health.getDetails().get("probeTarget"));
        assertEquals("products", health.getDetails().get("storageKey"));
        assertEquals(Set.of("AR", "PNPG"), health.getDetails().get("tenants"));
        assertTrue(health.getDetails().containsKey("latencyMs"));
        assertFalse(health.getDetails().containsKey("error"));
        verify(arBlob).getProperties();
        verify(pnpgBlob).getProperties();
    }

    @Test
    void returnsDownWhenOneTenantCatalogIsNotReadable() {
        doThrow(new RuntimeException("Status code 403")).when(pnpgBlob).getProperties();

        Health health = indicator.health();

        assertEquals(Status.DOWN, health.getStatus());
        assertTrue(health.getDetails().get("error").toString().contains("tenant PNPG"));
    }

    private BlobClient mockBlob(String tenantId) {
        TenantBlobClient tenantBlobClient = mock(TenantBlobClient.class);
        BlobClient blobClient = mock(BlobClient.class);
        when(blobClientProvider.clientFor(tenantId, "products")).thenReturn(tenantBlobClient);
        when(tenantBlobClient.blob("products.json")).thenReturn(blobClient);
        return blobClient;
    }
}
