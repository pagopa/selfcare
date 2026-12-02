package it.pagopa.selfcare.product.model;

import it.pagopa.selfcare.product.model.enums.InstitutionType;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Symmetric compatibility relation between institution types, built from the groups configured on
 * a product. Every group of n types makes each of its n*(n-1)/2 pairs compatible; groups are not
 * composed transitively ([[A,B],[B,C]] does not make A and C compatible).
 */
public final class InstitutionTypeCompatibility {

  private final Map<InstitutionType, Set<InstitutionType>> compatible =
      new EnumMap<>(InstitutionType.class);

  private InstitutionTypeCompatibility() {}

  public static InstitutionTypeCompatibility of(List<List<InstitutionType>> groups) {
    InstitutionTypeCompatibility compatibility = new InstitutionTypeCompatibility();
    if (Objects.isNull(groups)) {
      return compatibility;
    }
    for (List<InstitutionType> group : groups) {
      if (Objects.isNull(group)) {
        continue;
      }
      Set<InstitutionType> types = EnumSet.noneOf(InstitutionType.class);
      group.stream().filter(Objects::nonNull).forEach(types::add);
      for (InstitutionType type : types) {
        Set<InstitutionType> peers =
            compatibility.compatible.computeIfAbsent(
                type, key -> EnumSet.noneOf(InstitutionType.class));
        peers.addAll(types);
        peers.remove(type);
      }
    }
    return compatibility;
  }

  /** True when no group is configured: the product admits a single onboarding per institution. */
  public boolean isEmpty() {
    return compatible.isEmpty();
  }

  /** Two different types are compatible only if they share a group. */
  public boolean isCompatible(InstitutionType a, InstitutionType b) {
    return Objects.nonNull(a)
        && Objects.nonNull(b)
        && compatible.getOrDefault(a, Set.of()).contains(b);
  }

  /** Types in {@code active} that prevent a new onboarding of {@code candidate}. */
  public Set<InstitutionType> blockingTypes(
      InstitutionType candidate, Collection<InstitutionType> active) {
    return active.stream()
        .filter(type -> !isCompatible(candidate, type))
        .collect(Collectors.toSet());
  }
}
