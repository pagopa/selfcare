package it.pagopa.selfcare.registry.proxy.runner.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import it.pagopa.selfcare.registry.proxy.runner.model.AnacStation;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AnacDataServiceTest {

  @Mock AzureBlobStorageService storageService;

  @InjectMocks AnacDataService anacDataService;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(anacDataService, "containerName", "$web");
    ReflectionTestUtils.setField(anacDataService, "fileName", "anac-data.csv");
  }

  @Test
  void fetch() {
    String csv =
        "codiceIPA,codiceFiscaleGestore,denominazioneGestore,PEC,ANAC_incaricato,ANAC_abilitato\n"
            + ",12345678901,Società 1,pec1@test.it,true,true\n"
            + "IPA1,12345678902,Station 2,pec2@test.it,false,false\n"
            + " ,12345678903,Station 3,pec3@test.it,true,false\n";

    when(storageService.download("$web", "anac-data.csv"))
        .thenReturn(csv.getBytes(StandardCharsets.UTF_8));

    List<AnacStation> stations = anacDataService.fetch();

    assertEquals(2, stations.size());
    assertEquals("12345678901", stations.get(0).getTaxCode());
    assertEquals("Società 1", stations.get(0).getDescription());
    assertEquals("12345678903", stations.get(1).getTaxCode());
  }

  @Test
  void fetch_error() {
    when(storageService.download("$web", "anac-data.csv"))
        .thenThrow(new RuntimeException("Error"));
    List<AnacStation> stations = anacDataService.fetch();
    assertTrue(stations.isEmpty());
  }
}
