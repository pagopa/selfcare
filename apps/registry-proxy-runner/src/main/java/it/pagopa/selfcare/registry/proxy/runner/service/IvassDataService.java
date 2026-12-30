package it.pagopa.selfcare.registry.proxy.runner.service;

import com.opencsv.bean.CsvToBean;
import com.opencsv.bean.CsvToBeanBuilder;
import it.pagopa.selfcare.registry.proxy.runner.client.IvassHttpClient;
import it.pagopa.selfcare.registry.proxy.runner.model.IvassInsuranceCompany;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@Slf4j
@ApplicationScoped
public class IvassDataService {

  @Inject IvassHttpClient ivassHttpClient;

  @Inject AzureBlobStorageService storageService;

  @ConfigProperty(name = "ivass.registry-types-admitted")
  List<String> registryTypesAdmitted;

  @ConfigProperty(name = "ivass.work-types-admitted")
  List<String> workTypesAdmitted;

  @ConfigProperty(name = "ivass.source")
  String source;

  @ConfigProperty(name = "ivass.blob.container-name")
  String blobContainerName;

  @ConfigProperty(name = "ivass.blob.file-name")
  String blobFileName;

  /**
   * Fetches IVASS insurance companies from the configured source, parses the CSV, and filters by
   * registry/work types. In auto mode the blob fallback is used when the HTTP source fails or its
   * response cannot be parsed.
   */
  public List<IvassInsuranceCompany> fetch() {
    log.info("Fetching IVASS insurance companies...");
    try {
      return switch (source.trim().toLowerCase()) {
        case "http" -> fetchFromHttp();
        case "blob" -> fetchFromBlob();
        case "auto" -> fetchAutomatically();
        default ->
            throw new IllegalArgumentException(
                "Invalid IVASS source '" + source + "'. Expected one of: auto, http, blob");
      };
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.error("Interrupted while fetching IVASS insurance companies", e);
      return Collections.emptyList();
    } catch (Exception e) {
      log.error("Error fetching IVASS insurance companies", e);
      return Collections.emptyList();
    }
  }

  private List<IvassInsuranceCompany> fetchAutomatically() throws Exception {
    try {
      return fetchFromHttp();
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      log.warn(
          "IVASS HTTP source unavailable or invalid; falling back to blob '{}/{}': {}",
          blobContainerName,
          blobFileName,
          e.getMessage());
      return fetchFromBlob();
    }
  }

  private List<IvassInsuranceCompany> fetchFromHttp() throws Exception {
    log.info("Fetching IVASS insurance companies from HTTP source");
    byte[] zip = ivassHttpClient.retrieveDataSource();
    return parseFilterAndSave(extractFirstEntryFromZip(zip), "HTTP");
  }

  private List<IvassInsuranceCompany> fetchFromBlob() {
    log.info(
        "Fetching IVASS insurance companies from blob source '{}/{}'",
        blobContainerName,
        blobFileName);
    return parseFilterAndSave(storageService.download(blobContainerName, blobFileName), "blob");
  }

  private List<IvassInsuranceCompany> parseFilterAndSave(byte[] sourceData, String sourceName) {
    byte[] csv = removeUtf8Bom(sourceData);
    List<IvassInsuranceCompany> companies = parseCsv(csv);
    if (companies.isEmpty()) {
      throw new IllegalStateException("IVASS " + sourceName + " source did not contain valid CSV data");
    }
    storageService.saveDaily(csv, "opendata/ivass");
    List<IvassInsuranceCompany> filtered = filterCompanies(companies);
    log.info(
        "Fetched {} IVASS insurance companies from {} ({} after filtering)",
        companies.size(),
        sourceName,
        filtered.size());
    return filtered;
  }

  private List<IvassInsuranceCompany> parseCsv(byte[] csv) {
    try (Reader reader =
        new BufferedReader(
            new InputStreamReader(new ByteArrayInputStream(csv), StandardCharsets.UTF_8))) {
      CsvToBean<IvassInsuranceCompany> csvToBean =
          new CsvToBeanBuilder<IvassInsuranceCompany>(reader)
              .withType(IvassInsuranceCompany.class)
              .withSeparator(';')
              .build();
      return csvToBean.parse();
    } catch (Exception e) {
      log.error("Error parsing IVASS CSV", e);
      return Collections.emptyList();
    }
  }

  private List<IvassInsuranceCompany> filterCompanies(List<IvassInsuranceCompany> companies) {
    return companies.stream()
        .filter(c -> c.getDigitalAddress() != null && !c.getDigitalAddress().isBlank())
        .filter(c -> c.getWorkType() != null && workTypesAdmitted.contains(c.getWorkType()))
        .filter(
            c -> {
              if (c.getRegisterType() == null) return false;
              String registerTypePrefix = c.getRegisterType().replaceAll("\\s", "").split("-")[0];
              return registryTypesAdmitted.stream().anyMatch(registerTypePrefix::equals);
            })
        .toList();
  }

  byte[] extractFirstEntryFromZip(byte[] zipBytes) {
    int thresholdSize = 100_000_000; // 100 MB
    double thresholdRatio = 10;

    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
      ZipEntry entry = zis.getNextEntry();
      if (entry == null) {
        log.error("No entries found in IVASS zip file");
        return new byte[0];
      }

      try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[1024];
        int length;
        int totalSize = 0;
        while ((length = zis.read(buffer)) != -1) {
          totalSize += length;
          if ((double) totalSize / entry.getCompressedSize() > thresholdRatio) {
            log.error("Compression ratio exceeds the maximum allowed limit");
            return new byte[0];
          }
          if (totalSize > thresholdSize) {
            log.error("Extracted file size exceeds the maximum allowed limit");
            return new byte[0];
          }
          baos.write(buffer, 0, length);
        }
        return baos.toByteArray();
      }
    } catch (IOException e) {
      log.error("Error extracting file from IVASS zip", e);
      return new byte[0];
    }
  }

  byte[] removeUtf8Bom(byte[] csv) {
    if (csv.length > 3 && csv[0] == (byte) 0xEF && csv[1] == (byte) 0xBB && csv[2] == (byte) 0xBF) {
      return Arrays.copyOfRange(csv, 3, csv.length);
    }
    return csv;
  }
}
