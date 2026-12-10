package it.pagopa.selfcare.onboarding.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openapi.quarkus.product_json.model.InstitutionType;
import org.openapi.quarkus.product_json.model.ProductResponse;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class InstitutionTypeCompatibilityTest {

  private static final List<List<InstitutionType>> PSP_TSP =
      List.of(List.of(InstitutionType.PSP, InstitutionType.TSP));
  private static final List<List<InstitutionType>> TRIPLE =
      List.of(List.of(InstitutionType.PSP, InstitutionType.TSP, InstitutionType.PA));
  private static final List<List<InstitutionType>> NOT_TRANSITIVE =
      List.of(
          List.of(InstitutionType.PSP, InstitutionType.TSP),
          List.of(InstitutionType.TSP, InstitutionType.PA));

  static Stream<Arguments> cases() {
    return Stream.of(
        Arguments.of(null, List.of("PSP"), "TSP", true),
        Arguments.of(List.of(), List.of("PSP"), "TSP", true),
        Arguments.of(List.of(), List.of("PSP"), "PSP", true),
        Arguments.of(PSP_TSP, List.of("PSP"), "TSP", false),
        Arguments.of(PSP_TSP, List.of("TSP"), "PSP", false),
        Arguments.of(PSP_TSP, List.of("PSP"), "PSP", true),
        Arguments.of(PSP_TSP, List.of("PSP"), "PA", true),
        Arguments.of(PSP_TSP, List.of("PSP", "TSP"), "PSP", true),
        Arguments.of(PSP_TSP, Arrays.asList((String) null), "TSP", true),
        Arguments.of(PSP_TSP, List.of("PSP"), null, true),
        Arguments.of(TRIPLE, List.of("PSP", "TSP"), "PA", false),
        Arguments.of(NOT_TRANSITIVE, List.of("PSP"), "TSP", false),
        Arguments.of(NOT_TRANSITIVE, List.of("PSP"), "PA", true),
        Arguments.of(NOT_TRANSITIVE, List.of("PSP", "TSP"), "PA", true),
        Arguments.of(
            Arrays.asList(null, Arrays.asList(InstitutionType.PSP, null, InstitutionType.TSP)),
            List.of("PSP"),
            "TSP",
            false));
  }

  @ParameterizedTest
  @MethodSource("cases")
  void isBlockedBy(
      List<List<InstitutionType>> matrix, List<String> active, String candidate, boolean blocked) {
    ProductResponse product = new ProductResponse();
    product.setCompatibleInstitutionTypes(matrix);

    assertEquals(
        blocked, InstitutionTypeCompatibility.of(product).isBlockedBy(active, candidate));
  }

  @Test
  void nullProductBlocksEveryActiveOnboarding() {
    assertEquals(true, InstitutionTypeCompatibility.of(null).isBlockedBy(List.of("PSP"), "TSP"));
  }
}
