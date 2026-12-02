package it.pagopa.selfcare.dashboard.health;

import it.pagopa.selfcare.commons.health.spring.AbstractBlobStorageReadinessIndicator;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.dashboard.config.DashboardConfig;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

import static it.pagopa.selfcare.dashboard.config.TenantProductCatalogService.PRODUCTS_STORAGE_KEY;

@Component("productBlobStorageReadiness")
public class ProductBlobStorageReadinessIndicator extends AbstractBlobStorageReadinessIndicator {

    private static final String TENANT_SPECIFIC = "tenant-specific";

    private final TenantBlobClientProvider blobClientProvider;
    private final TenantRegistry tenantRegistry;
    private final String productFilePath;

    public ProductBlobStorageReadinessIndicator(
            TenantBlobClientProvider blobClientProvider,
            TenantRegistry tenantRegistry,
            DashboardConfig dashboardConfig) {
        this.blobClientProvider = blobClientProvider;
        this.tenantRegistry = tenantRegistry;
        this.productFilePath = dashboardConfig.getBlobStorage().getFilepathProduct();
    }

    @Override
    protected String checkName() {
        return "blob-storage-product";
    }

    @Override
    protected String account() {
        return TENANT_SPECIFIC;
    }

    @Override
    protected String container() {
        return TENANT_SPECIFIC;
    }

    @Override
    protected String probeTarget() {
        return productFilePath;
    }

    @Override
    protected void probe() {
        tenantRegistry.supportedTenantIds().forEach(tenantId -> {
            try {
                blobClientProvider.clientFor(tenantId, PRODUCTS_STORAGE_KEY)
                        .blob(productFilePath)
                        .getProperties();
            } catch (RuntimeException exception) {
                throw new IllegalStateException(
                        "Blob storage probe failed for tenant " + tenantId + " and key " + PRODUCTS_STORAGE_KEY);
            }
        });
    }

    @Override
    protected Map<String, Object> data() {
        Map<String, Object> details = new HashMap<>(super.data());
        details.put("tenants", tenantRegistry.supportedTenantIds());
        details.put("storageKey", PRODUCTS_STORAGE_KEY);
        return details;
    }
}
