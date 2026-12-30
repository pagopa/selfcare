package it.pagopa.selfcare.registry.proxy.runner.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import com.azure.core.util.BinaryData;
import com.azure.storage.blob.BlobClient;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClient;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AzureBlobStorageServiceTest {

  @Mock BlobServiceClient blobServiceClient;
  @Mock BlobContainerClient blobContainerClient;
  @Mock BlobClient blobClient;

  @Test
  void downloadRejectsUnconfiguredStorage() {
    AzureBlobStorageService service =
        new AzureBlobStorageService(
            Optional.empty(), Optional.empty(), Optional.of("selc-opendata"), Optional.empty());

    assertThrows(IllegalStateException.class, () -> service.download("$web", "anac-data.csv"));
  }

  @Test
  void downloadReadsRequestedBlob() {
    byte[] expected = "test-data".getBytes(StandardCharsets.UTF_8);
    AzureBlobStorageService service =
        new AzureBlobStorageService(
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    ReflectionTestUtils.setField(service, "serviceClient", blobServiceClient);
    ReflectionTestUtils.setField(service, "enabled", true);
    when(blobServiceClient.getBlobContainerClient("$web")).thenReturn(blobContainerClient);
    when(blobContainerClient.getBlobClient("ivass-data.csv")).thenReturn(blobClient);
    when(blobClient.downloadContent()).thenReturn(BinaryData.fromBytes(expected));

    assertArrayEquals(expected, service.download("$web", "ivass-data.csv"));
  }
}
