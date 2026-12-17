package it.pagopa.selfcare.document.config;

import eu.europa.esig.dss.model.job.DownloadInfoRecord;
import eu.europa.esig.dss.model.tsl.LOTLInfo;
import eu.europa.esig.dss.model.tsl.TLInfo;
import eu.europa.esig.dss.model.tsl.TLParsingInfoRecord;
import eu.europa.esig.dss.model.tsl.TLValidationJobSummary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrustedListsCertificateSourceConfigTest {

  @Test
  void logTrustedListsSummaryCountsFailedTrustedLists() {
    TLInfo okTl = tlInfo(TLInfo.class, "https://ok.example/tl.xml", "AT", false);
    TLInfo failedTl = tlInfo(TLInfo.class, "https://ko.example/tl.xml", "IT", true);
    LOTLInfo lotl = tlInfo(LOTLInfo.class, "https://lotl.example/lotl.xml", "EU", false);
    when(lotl.getTLInfos()).thenReturn(List.of(okTl, failedTl));

    TLValidationJobSummary summary = new TLValidationJobSummary(List.of(lotl), List.of());

    assertEquals(1, TrustedListsCertificateSourceConfig.logTrustedListsSummary(summary));
  }

  @Test
  void logTrustedListsSummaryDoesNotThrowOnInvalidSummary() {
    assertEquals(-1, TrustedListsCertificateSourceConfig.logTrustedListsSummary(null));
  }

  private static <T extends TLInfo> T tlInfo(Class<T> type, String url, String territory, boolean downloadError) {
    T tlInfo = mock(type);
    DownloadInfoRecord download = mock(DownloadInfoRecord.class);
    when(download.isError()).thenReturn(downloadError);
    when(download.getExceptionMessage()).thenReturn(downloadError ? "Unable to process GET call" : null);
    TLParsingInfoRecord parsing = mock(TLParsingInfoRecord.class);
    when(parsing.getTerritory()).thenReturn(territory);
    when(parsing.isResultExist()).thenReturn(!downloadError);
    when(parsing.getCertNumber()).thenReturn(10);
    when(tlInfo.getUrl()).thenReturn(url);
    when(tlInfo.getDownloadCacheInfo()).thenReturn(download);
    when(tlInfo.getParsingCacheInfo()).thenReturn(parsing);
    return tlInfo;
  }
}
