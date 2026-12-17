package it.pagopa.selfcare.dashboard.health;

import it.pagopa.selfcare.commons.health.spring.AbstractBlobStorageReadinessIndicator;
import it.pagopa.selfcare.commons.tenant.TenantRegistry;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

import static it.pagopa.selfcare.dashboard.client.azure_storage.AzureBlobClient.INSTITUTION_LOGOS_STORAGE_KEY;

@Component("institutionLogoBlobStorageReadiness")
@Profile("AzureStorage")
public class InstitutionLogoBlobStorageReadinessIndicator
        extends AbstractBlobStorageReadinessIndicator {

    private static final String TENANT_SPECIFIC = "tenant-specific";
    private static final String PROBE_BLOB = "readiness-probe";

    private final TenantBlobClientProvider blobClientProvider;
    private final TenantRegistry tenantRegistry;

    public InstitutionLogoBlobStorageReadinessIndicator(
            TenantBlobClientProvider blobClientProvider,
            TenantRegistry tenantRegistry) {
        this.blobClientProvider = blobClientProvider;
        this.tenantRegistry = tenantRegistry;
    }

    @Override
    protected String checkName() {
        return "blob-storage-institution-logo";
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
    protected void probe() {
        tenantRegistry.supportedTenantIds().forEach(tenantId -> {
            try {
                blobClientProvider.clientFor(tenantId, INSTITUTION_LOGOS_STORAGE_KEY)
                        .blob(PROBE_BLOB)
                        .getContainerClient()
                        .getProperties();
            } catch (RuntimeException exception) {
                throw new IllegalStateException(
                        "Blob storage probe failed for tenant " + tenantId + " and key " + INSTITUTION_LOGOS_STORAGE_KEY);
            }
        });
    }

    @Override
    protected Map<String, Object> data() {
        Map<String, Object> details = new HashMap<>(super.data());
        details.put("tenants", tenantRegistry.supportedTenantIds());
        details.put("storageKey", INSTITUTION_LOGOS_STORAGE_KEY);
        return details;
    }
}
