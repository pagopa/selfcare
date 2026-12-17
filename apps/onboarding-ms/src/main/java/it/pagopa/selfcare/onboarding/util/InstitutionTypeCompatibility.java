package it.pagopa.selfcare.onboarding.util;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.openapi.quarkus.product_json.model.InstitutionType;
import org.openapi.quarkus.product_json.model.ProductResponse;

/**
 * Symmetric compatibility relation between institution types, built from the groups configured on
 * a product ({@code compatibleInstitutionTypes}). Every group makes each of its pairs compatible;
 * groups are not composed transitively ([[A,B],[B,C]] does not make A and C compatible).
 */
public final class InstitutionTypeCompatibility {

  private final Map<String, Set<String>> compatible;

  private InstitutionTypeCompatibility(Map<String, Set<String>> compatible) {
    this.compatible = compatible;
  }

  public static InstitutionTypeCompatibility of(ProductResponse product) {
    Map<String, Set<String>> compatible = new HashMap<>();
    List<List<InstitutionType>> groups =
        Objects.isNull(product) ? null : product.getCompatibleInstitutionTypes();
    if (Objects.nonNull(groups)) {
      groups.stream()
          .filter(Objects::nonNull)
          .map(
              group ->
                  group.stream().filter(Objects::nonNull).map(Enum::name).distinct().toList())
          .forEach(group -> group.forEach(type -> addPeers(compatible, type, group)));
    }
    return new InstitutionTypeCompatibility(compatible);
  }

  private static void addPeers(
      Map<String, Set<String>> compatible, String type, List<String> group) {
    Set<String> peers = compatible.computeIfAbsent(type, key -> new HashSet<>());
    peers.addAll(group);
    peers.remove(type);
  }

  /**
   * True when the new onboarding must be rejected as duplicate: some active onboarding has an
   * unknown type, the same type, or a type not compatible with {@code candidate}. Without a matrix
   * every active onboarding blocks.
   */
  public boolean isBlockedBy(Collection<String> activeTypes, String candidate) {
    return activeTypes.stream().anyMatch(active -> !isCompatible(active, candidate));
  }

  private boolean isCompatible(String a, String b) {
    return Objects.nonNull(a)
        && Objects.nonNull(b)
        && compatible.getOrDefault(a, Set.of()).contains(b);
  }
}
