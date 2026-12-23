package it.pagopa.selfcare.registry.proxy.runner.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import it.pagopa.selfcare.registry.proxy.runner.client.AzureSearchRestClient;
import it.pagopa.selfcare.registry.proxy.runner.model.AnacStation;
import it.pagopa.selfcare.registry.proxy.runner.model.AnacStationIndex;
import it.pagopa.selfcare.registry.proxy.runner.model.IpaInstitutionIndex;
import it.pagopa.selfcare.registry.proxy.runner.model.IvassInsuranceCompany;
import it.pagopa.selfcare.registry.proxy.runner.model.IvassInsuranceCompanyIndex;
import it.pagopa.selfcare.registry.proxy.runner.model.SearchServiceIndexRequest;
import it.pagopa.selfcare.registry.proxy.runner.model.SearchServiceIndexResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Lifecycle of the indexes without an updateDate field (ANAC stations, IVASS companies). */
@ExtendWith(MockitoExtension.class)
class RegistryIndexWriterServiceTest {

  @Mock AzureSearchRestClient azureSearchRestClient;

  @Test
  void stations_upsertsSourceAndDeletesStaleDocuments() {
    StationIndexWriterService service = new StationIndexWriterService(azureSearchRestClient);
    service.indexName = "station-idx";
    service.apiVersion = "1.0";
    mockIndexed("station-idx", "00123456789", "STALE");
    AnacStation station = new AnacStation();
    station.setRawTaxCode("123456789");

    service.index(List.of(station));

    List<SearchServiceIndexRequest> requests = captureRequests("station-idx");
    AnacStationIndex upserted = (AnacStationIndex) requests.get(0).getValue().get(0);
    assertEquals("00123456789", upserted.getId());
    assertDeletesStale(requests.get(1));
  }

  @Test
  void insuranceCompanies_upsertsSourceAndDeletesStaleDocuments() {
    InsuranceCompanyIndexWriterService service =
        new InsuranceCompanyIndexWriterService(azureSearchRestClient);
    service.indexName = "company-idx";
    service.apiVersion = "1.0";
    mockIndexed("company-idx", "IV1", "STALE");
    IvassInsuranceCompany company = new IvassInsuranceCompany();
    company.setOriginId("IV1");

    service.index(List.of(company));

    List<SearchServiceIndexRequest> requests = captureRequests("company-idx");
    IvassInsuranceCompanyIndex upserted =
        (IvassInsuranceCompanyIndex) requests.get(0).getValue().get(0);
    assertEquals("IV1", upserted.getId());
    assertDeletesStale(requests.get(1));
  }

  @Test
  void sourceWithoutValidIds_leavesIndexUntouched() {
    StationIndexWriterService service = new StationIndexWriterService(azureSearchRestClient);

    service.index(List.of(new AnacStation()));

    verifyNoInteractions(azureSearchRestClient);
  }

  private void mockIndexed(String indexName, String... ids) {
    SearchServiceIndexResponse response = new SearchServiceIndexResponse();
    response.setValue(
        java.util.Arrays.stream(ids)
            .map(
                id -> {
                  IpaInstitutionIndex document = new IpaInstitutionIndex();
                  document.setId(id);
                  return document;
                })
            .toList());
    when(azureSearchRestClient.search(
            eq(indexName), eq("1.0"), eq("*"), eq("id"), eq(true), eq(1000), eq(0), any()))
        .thenReturn(response);
  }

  private List<SearchServiceIndexRequest> captureRequests(String indexName) {
    ArgumentCaptor<SearchServiceIndexRequest> captor =
        ArgumentCaptor.forClass(SearchServiceIndexRequest.class);
    verify(azureSearchRestClient, times(2)).index(eq(indexName), eq("1.0"), captor.capture());
    return captor.getAllValues();
  }

  private void assertDeletesStale(SearchServiceIndexRequest request) {
    assertEquals(
        List.of(Map.of("@search.action", "delete", "id", "STALE")), request.getValue());
  }
}
