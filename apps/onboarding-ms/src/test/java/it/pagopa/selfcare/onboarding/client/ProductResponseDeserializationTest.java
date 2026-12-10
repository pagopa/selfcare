package it.pagopa.selfcare.onboarding.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.openapi.quarkus.product_json.model.InstitutionType;
import org.openapi.quarkus.product_json.model.ProductResponse;

class ProductResponseDeserializationTest {

  private final ObjectMapper mapper =
      new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

  @Test
  void deserializesCompatibleInstitutionTypes() throws Exception {
    String json = "{\"productId\":\"prod-rtp\",\"compatibleInstitutionTypes\":[[\"PSP\",\"TSP\"]]}";

    ProductResponse response = mapper.readValue(json, ProductResponse.class);

    assertEquals(
        List.of(List.of(InstitutionType.PSP, InstitutionType.TSP)),
        response.getCompatibleInstitutionTypes());
  }

  @Test
  void deserializesWithoutCompatibleInstitutionTypes() throws Exception {
    ProductResponse response = mapper.readValue("{\"productId\":\"prod-io\"}", ProductResponse.class);

    assertNull(response.getCompatibleInstitutionTypes());
  }
}
