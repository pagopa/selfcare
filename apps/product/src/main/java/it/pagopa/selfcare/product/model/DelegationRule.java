package it.pagopa.selfcare.product.model;

import it.pagopa.selfcare.product.model.enums.DelegationType;
import it.pagopa.selfcare.product.model.enums.InstitutionType;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Institution types allowed for the delegator ({@code from}) and the delegate ({@code to}) of the
 * delegations of a type on the product. An absent or empty list puts no constraint on that side.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DelegationRule {
  private DelegationType delegationType;
  private List<InstitutionType> fromInstitutionTypes;
  private List<InstitutionType> toInstitutionTypes;
}
