package it.pagopa.selfcare.registry.proxy.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import it.pagopa.selfcare.registry.proxy.runner.service.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RegistryProxyMainTest {

  @Mock AnacDataService anacDataService;
  @Mock StationIndexWriterService stationIndexWriterService;
  @Mock IpaInstitutionOpenDataService ipaInstitutionOpenDataService;
  @Mock InstitutionIndexWriterService institutionIndexWriterService;
  @Mock IpaAOOOpenDataService ipaAooOpenDataService;
  @Mock IpaAOOIndexWriterService ipaAOOIndexWriterService;
  @Mock IpaCategoryOpenDataService ipaCategoryOpenDataService;
  @Mock CategoryIndexWriterService categoryIndexWriterService;
  @Mock IpaUoOpenDataService ipaUoOpenDataService;
  @Mock IpaUOIndexWriterService ipaUOIndexWriterService;
  @Mock IvassDataService ivassDataService;
  @Mock InsuranceCompanyIndexWriterService insuranceCompanyIndexWriterService;
  @Mock OnboardingStatusUpdateService onboardingStatusUpdateService;

  @InjectMocks RegistryProxyMain registryProxyMain;

  @Test
  void runUpdatesAllIndexesIncludingAnacAndIvass() {
    when(anacDataService.fetch()).thenReturn(List.of());
    when(ivassDataService.fetch()).thenReturn(List.of());

    assertEquals(0, registryProxyMain.run());

    verify(stationIndexWriterService).index(List.of());
    verify(insuranceCompanyIndexWriterService).index(List.of());
  }

  @Test
  void runContinuesWhenOneIndexUpdateFails() {
    when(ivassDataService.fetch()).thenReturn(List.of());
    doThrow(new IllegalStateException("IVASS unavailable"))
        .when(insuranceCompanyIndexWriterService)
        .index(anyList());

    assertEquals(0, registryProxyMain.run());

    verify(stationIndexWriterService).index(anyList());
    verify(insuranceCompanyIndexWriterService).index(List.of());
  }
}
