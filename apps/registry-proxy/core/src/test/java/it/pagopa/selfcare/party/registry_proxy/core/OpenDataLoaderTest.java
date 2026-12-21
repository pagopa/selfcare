package it.pagopa.selfcare.party.registry_proxy.core;

import static org.mockito.Mockito.*;

import it.pagopa.selfcare.party.registry_proxy.connector.api.IndexWriterService;
import it.pagopa.selfcare.party.registry_proxy.connector.api.IvassDataConnector;
import it.pagopa.selfcare.party.registry_proxy.connector.api.OpenDataConnector;
import it.pagopa.selfcare.party.registry_proxy.connector.model.AOO;
import it.pagopa.selfcare.party.registry_proxy.connector.model.Category;
import it.pagopa.selfcare.party.registry_proxy.connector.model.Institution;
import it.pagopa.selfcare.party.registry_proxy.connector.model.InsuranceCompany;
import it.pagopa.selfcare.party.registry_proxy.connector.model.Station;
import it.pagopa.selfcare.party.registry_proxy.connector.model.UO;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {OpenDataLoader.class})
@TestPropertySource(properties = "app.startup.ipa-institution-indexing.enabled=true")
class OpenDataLoaderTest {

  @MockBean private OpenDataConnector openDataConnector;

  @MockBean private ANACService anacService;

  @MockBean private IvassDataConnector ivassDataConnector;

  @MockBean(name = "institutionIndexWriterService")
  private IndexWriterService<Institution> institutionIndexWriterService;

  @MockBean private IndexWriterService<Category> categoryIndexWriterService;

  @MockBean private IndexWriterService<AOO> aooIndexWriterService;

  @MockBean private IndexWriterService<UO> uoIndexWriterService;

  @MockBean private IndexWriterService<Station> pdndIndexWriterService;

  @MockBean private IndexWriterService<InsuranceCompany> ivassIndexWriterService;

  @Autowired private OpenDataLoader openDataLoader;

  @Test
  void run() {
    // given
    final List institutions = List.of();
    when(openDataConnector.getInstitutions()).thenReturn(institutions);
    final List categories = List.of();
    when(openDataConnector.getCategories()).thenReturn(categories);
    final List aoos = List.of();
    when(openDataConnector.getAOOs()).thenReturn(aoos);
    final List uos = List.of();
    when(openDataConnector.getUOs()).thenReturn(uos);
    final List stations = List.of();
    final List insuranceCompanies = List.of();
    when(anacService.loadStations()).thenReturn(stations);
    when(ivassDataConnector.getInsurances()).thenReturn(insuranceCompanies);
    // when
    openDataLoader.run();
    // then
    verify(openDataConnector, times(1)).getInstitutions();
    verify(institutionIndexWriterService, times(1)).adds(institutions);
    verify(openDataConnector, times(1)).getCategories();
    verify(categoryIndexWriterService, times(1)).adds(categories);
    verify(aooIndexWriterService, times(1)).adds(aoos);
    verify(uoIndexWriterService, times(1)).adds(uos);
    verify(pdndIndexWriterService, times(1)).adds(stations);
    verify(anacService, times(1)).loadStations();
    verify(ivassIndexWriterService, times(1)).adds(insuranceCompanies);
  }

  @Test
  void run_ipaIndexingDisabled() {
    // given
    final List stations = List.of();
    final List insuranceCompanies = List.of();
    when(anacService.loadStations()).thenReturn(stations);
    when(ivassDataConnector.getInsurances()).thenReturn(insuranceCompanies);
    OpenDataLoader loader =
        new OpenDataLoader(
            List.of(openDataConnector),
            institutionIndexWriterService,
            categoryIndexWriterService,
            aooIndexWriterService,
            uoIndexWriterService,
            pdndIndexWriterService,
            ivassIndexWriterService,
            anacService,
            ivassDataConnector,
            false);
    // when
    loader.run();
    // then
    verify(openDataConnector, never()).getInstitutions();
    verify(openDataConnector, never()).getCategories();
    verify(openDataConnector, never()).getAOOs();
    verify(openDataConnector, never()).getUOs();
    verifyNoInteractions(institutionIndexWriterService);
    verifyNoInteractions(categoryIndexWriterService);
    verifyNoInteractions(aooIndexWriterService);
    verifyNoInteractions(uoIndexWriterService);
    verify(pdndIndexWriterService, times(1)).adds(stations);
    verify(ivassIndexWriterService, times(1)).adds(insuranceCompanies);
  }

  @Test
  void run_forceReindexOverridesDisabledFlag() {
    // given
    final List institutions = List.of();
    when(openDataConnector.getInstitutions()).thenReturn(institutions);
    when(openDataConnector.getCategories()).thenReturn(List.of());
    when(openDataConnector.getAOOs()).thenReturn(List.of());
    when(openDataConnector.getUOs()).thenReturn(List.of());
    when(anacService.loadStations()).thenReturn(List.of());
    when(ivassDataConnector.getInsurances()).thenReturn(List.of());
    OpenDataLoader loader =
        new OpenDataLoader(
            List.of(openDataConnector),
            institutionIndexWriterService,
            categoryIndexWriterService,
            aooIndexWriterService,
            uoIndexWriterService,
            pdndIndexWriterService,
            ivassIndexWriterService,
            anacService,
            ivassDataConnector,
            false);
    // when
    loader.run("--force-reindex");
    // then
    verify(institutionIndexWriterService, times(1)).addsForced(institutions);
    verify(institutionIndexWriterService, never()).adds(any());
    verify(openDataConnector, times(1)).getCategories();
    verify(categoryIndexWriterService, times(1)).adds(any());
    verify(openDataConnector, times(1)).getAOOs();
    verify(aooIndexWriterService, times(1)).adds(any());
    verify(openDataConnector, times(1)).getUOs();
    verify(uoIndexWriterService, times(1)).adds(any());
  }
}
