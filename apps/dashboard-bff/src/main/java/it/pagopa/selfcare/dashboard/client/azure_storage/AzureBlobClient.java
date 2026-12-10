package it.pagopa.selfcare.dashboard.client.azure_storage;

import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.models.BlobHttpHeaders;
import it.pagopa.selfcare.commons.tenant.storage.TenantBlobClientProvider;
import it.pagopa.selfcare.dashboard.connector.api.FileStorageConnector;
import it.pagopa.selfcare.dashboard.exception.FileUploadException;
import lombok.extern.slf4j.Slf4j;
import org.owasp.encoder.Encode;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

import java.io.InputStream;

@Slf4j
@Service
@Profile("AzureStorage")
public class AzureBlobClient implements FileStorageConnector {

    public static final String INSTITUTION_LOGOS_STORAGE_KEY = "institution-logos";

    private final TenantBlobClientProvider blobClientProvider;

    AzureBlobClient(TenantBlobClientProvider blobClientProvider) {
        this.blobClientProvider = blobClientProvider;
    }

    @Override
    public void uploadInstitutionLogo(InputStream file, String fileName, String contentType) throws FileUploadException {
        if (log.isDebugEnabled()) {
            log.trace("uploadInstitutionLogo");
            log.debug("uploadInstitutionLogo fileName = {}, contentType = {}", Encode.forJava(fileName), Encode.forJava(contentType));
        }

        try {
            final BlobClient blob = blobClientProvider
                    .clientForCurrentTenant(INSTITUTION_LOGOS_STORAGE_KEY)
                    .blob(fileName);
            blob.upload(file);
            blob.setHttpHeaders(new BlobHttpHeaders().setContentType(contentType));
            log.info("Uploaded {}", Encode.forJava(fileName));

        } catch (Exception ex) {
            throw new FileUploadException(ex);
        }
    }

}
