package it.pagopa.selfcare.registry.proxy.runner.service;

import com.opencsv.bean.CsvToBean;
import com.opencsv.bean.CsvToBeanBuilder;
import it.pagopa.selfcare.registry.proxy.runner.model.AnacStation;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Slf4j
@ApplicationScoped
public class AnacDataService {

  @Inject AzureBlobStorageService storageService;

  @ConfigProperty(name = "anac.blob.container-name")
  String containerName;

  @ConfigProperty(name = "anac.blob.file-name")
  String fileName;

  /**
   * Reads the ANAC stations CSV from Blob Storage (the same file used by registry-proxy) and
   * filters out records that have an originId (same logic as the existing ANACServiceImpl).
   */
  public List<AnacStation> fetch() {
    log.info("Fetching ANAC stations...");
    try {
      byte[] csv = storageService.download(containerName, fileName);
      storageService.saveDaily(csv, "opendata/anac");
      try (Reader reader =
          new BufferedReader(
              new InputStreamReader(new ByteArrayInputStream(csv), StandardCharsets.UTF_8))) {
        CsvToBean<AnacStation> csvToBean =
            new CsvToBeanBuilder<AnacStation>(reader)
                .withType(AnacStation.class)
                .withIgnoreLeadingWhiteSpace(true)
                .build();
        List<AnacStation> stations =
            csvToBean.parse().stream()
                .filter(station -> station.getOriginId() == null || station.getOriginId().isBlank())
                .toList();
        log.info("Fetched {} ANAC stations (after filtering)", stations.size());
        return stations;
      }
    } catch (Exception e) {
      log.error("Error fetching ANAC stations", e);
      return Collections.emptyList();
    }
  }
}
