package it.pagopa.selfcare.product.entity;

import it.pagopa.selfcare.onboarding.common.InstitutionType;

import java.util.List;
import java.util.Objects;

/**
 * Institution types allowed for the delegator ({@code from}) and the delegate ({@code to}) of the
 * delegations of a type ({@code PT}, {@code AOO}, {@code EA}, {@code MEMBERSHIP}, {@code RECIPIENT})
 * on a product. An absent or empty list puts no constraint on that side.
 */
public class DelegationRule {

    private String delegationType;
    private List<InstitutionType> fromInstitutionTypes;
    private List<InstitutionType> toInstitutionTypes;

    public DelegationRule() {
    }

    public DelegationRule(String delegationType, List<InstitutionType> fromInstitutionTypes,
                          List<InstitutionType> toInstitutionTypes) {
        this.delegationType = delegationType;
        this.fromInstitutionTypes = fromInstitutionTypes;
        this.toInstitutionTypes = toInstitutionTypes;
    }

    public String getDelegationType() {
        return delegationType;
    }

    public void setDelegationType(String delegationType) {
        this.delegationType = delegationType;
    }

    public List<InstitutionType> getFromInstitutionTypes() {
        return fromInstitutionTypes;
    }

    public void setFromInstitutionTypes(List<InstitutionType> fromInstitutionTypes) {
        this.fromInstitutionTypes = fromInstitutionTypes;
    }

    public List<InstitutionType> getToInstitutionTypes() {
        return toInstitutionTypes;
    }

    public void setToInstitutionTypes(List<InstitutionType> toInstitutionTypes) {
        this.toInstitutionTypes = toInstitutionTypes;
    }

    /** Whether the delegator ({@code from}) can have this institution type. */
    public boolean allowsFrom(InstitutionType institutionType) {
        return allows(fromInstitutionTypes, institutionType);
    }

    /** Whether the delegate ({@code to}) can have this institution type. */
    public boolean allowsTo(InstitutionType institutionType) {
        return allows(toInstitutionTypes, institutionType);
    }

    private static boolean allows(List<InstitutionType> allowed, InstitutionType institutionType) {
        return Objects.isNull(allowed) || allowed.isEmpty() || allowed.contains(institutionType);
    }
}
