package it.pagopa.selfcare.product.model.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import lombok.extern.slf4j.Slf4j;
import org.owasp.encoder.Encode;

/**
 * Delegation types of institution-ms that a product can constrain with {@code delegationRules}.
 * products.json publishes them as strings: a new type only needs to be added here.
 */
@Slf4j
public enum DelegationType {
  PT,
  AOO,
  EA,
  MEMBERSHIP,
  RECIPIENT;

  /** Unknown values are deserialized as {@code null}, reported by the product validation. */
  @JsonCreator
  public static DelegationType from(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    for (DelegationType type : values()) {
      if (type.name().equalsIgnoreCase(value.trim())) {
        return type;
      }
    }
    log.warn("Unknown DelegationType '{}'", Encode.forJava(value));
    return null;
  }
}
