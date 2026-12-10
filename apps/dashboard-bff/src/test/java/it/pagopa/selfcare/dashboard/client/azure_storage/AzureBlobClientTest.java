package it.pagopa.selfcare.dashboard.client.azure_storage;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.models.BlobHttpHeaders;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClient;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.dashboard.exception.FileUploadException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AzureBlobClientTest {

    private final TenantBlobClientProvider blobClientProvider = mock(TenantBlobClientProvider.class);
    private final AzureBlobClient azureBlobClient = new AzureBlobClient(blobClientProvider);

    @Test
    void uploadsLogoInCurrentTenantStorage() throws FileUploadException {
        TenantBlobClient tenantBlobClient = mock(TenantBlobClient.class);
        BlobClient blobClient = mock(BlobClient.class);
        when(blobClientProvider.clientForCurrentTenant("institution-logos")).thenReturn(tenantBlobClient);
        when(tenantBlobClient.blob("institutions/id/logo.png")).thenReturn(blobClient);
        InputStream logo = new ByteArrayInputStream(new byte[]{1});

        azureBlobClient.uploadInstitutionLogo(logo, "institutions/id/logo.png", "image/png");

        verify(blobClient).upload(logo);
        ArgumentCaptor<BlobHttpHeaders> headers = ArgumentCaptor.forClass(BlobHttpHeaders.class);
        verify(blobClient).setHttpHeaders(headers.capture());
        assertEquals("image/png", headers.getValue().getContentType());
    }

    @Test
    void wrapsStorageFailures() {
        when(blobClientProvider.clientForCurrentTenant("institution-logos"))
                .thenThrow(new IllegalStateException("tenant not resolved"));
        InputStream logo = new ByteArrayInputStream(new byte[]{1});

        assertThrows(FileUploadException.class,
                () -> azureBlobClient.uploadInstitutionLogo(logo, "institutions/id/logo.png", "image/png"));
        verify(blobClientProvider, never()).clientFor(any(), any());
    }
}
