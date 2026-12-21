package it.pagopa.selfcare.onboarding.service.helper;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import org.apache.commons.lang3.StringUtils;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Function;

/**
 * Key used to look up the onboardings of an institution, regardless of the origin it presents
 * itself with. It is the single place where the lookup key is decided.
 *
 * <p>{@code taxCode} is either the institution tax code or, for personal institutions,
 * the user registry identifier; {@code originId} is set only for origin-based lookups.
 */
record InstitutionIdentity(String taxCode, String originId) {

    /**
     * Origins whose institutions can be identified without a tax code, by {@code origin + originId}.
     * Every other origin must provide the tax code: a new origin is safe by default and has to be
     * added here explicitly to be exempted.
     */
    static final Set<Origin> ORIGIN_IDENTIFIABLE_WITHOUT_TAX_CODE = EnumSet.of(Origin.IVASS);

    /**
     * Origins that are also identifiable by {@code origin + originId} when the institution is
     * imported: the tax code is then retrieved from the registry after the duplicate check.
     */
    static final Set<Origin> ORIGIN_IDENTIFIABLE_WHEN_IMPORTED = EnumSet.of(Origin.IPA);

    /**
     * Decides the lookup key.
     * <ol>
     *   <li>personal institution ({@code PRV_PF}): user registry identifier (empty when the user
     *       does not exist);</li>
     *   <li>tax code present: tax code, origin and originId are ignored;</li>
     *   <li>no tax code and origin identifiable without it: origin identifier;</li>
     *   <li>otherwise: {@link InvalidRequestException}.</li>
     * </ol>
     *
     * @param userIdResolver resolves the user registry identifier from a personal tax code, or
     *                       emits {@code null} when the user is not found
     * @return the identity, or {@code null} item when a personal user cannot be found
     */
    static Uni<InstitutionIdentity> resolve(String taxCode, String origin, String originId,
                                            InstitutionType institutionType, boolean imported,
                                            Function<String, Uni<String>> userIdResolver) {
        if (InstitutionType.PRV_PF.equals(institutionType)) {
            return userIdResolver.apply(taxCode)
                    .map(userId -> userId == null ? null : new InstitutionIdentity(userId, userId));
        }
        if (StringUtils.isNotBlank(taxCode)) {
            return Uni.createFrom().item(new InstitutionIdentity(taxCode, originId));
        }
        if (isIdentifiableWithoutTaxCode(origin, imported)) {
            return Uni.createFrom().item(new InstitutionIdentity(taxCode, originId));
        }
        return Uni.createFrom().failure(new InvalidRequestException(
                String.format("taxCode is required to verify the onboarding of an institution with origin %s", origin)));
    }

    private static boolean isIdentifiableWithoutTaxCode(String origin, boolean imported) {
        return ORIGIN_IDENTIFIABLE_WITHOUT_TAX_CODE.stream().anyMatch(o -> o.name().equals(origin))
                || (imported && ORIGIN_IDENTIFIABLE_WHEN_IMPORTED.stream().anyMatch(o -> o.name().equals(origin)));
    }
}
