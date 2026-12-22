package it.pagopa.selfcare.product.model;

import it.pagopa.selfcare.product.model.enums.InstitutionType;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DelegationRule {
  private String delegationType;
  private List<InstitutionType> fromInstitutionTypes;
  private List<InstitutionType> toInstitutionTypes;
}
