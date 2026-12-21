package it.pagopa.selfcare.onboarding.service.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.UniAssertSubscriber;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class InstitutionIdentityTest {

    private static final Function<String, Uni<String>> USER_FOUND = cf -> Uni.createFrom().item("user-id");
    private static final Function<String, Uni<String>> USER_NOT_FOUND = cf -> Uni.createFrom().nullItem();

    private static UniAssertSubscriber<InstitutionIdentity> resolve(
            String taxCode, String origin, InstitutionType type, boolean imported,
            Function<String, Uni<String>> resolver) {
        return InstitutionIdentity.resolve(taxCode, origin, "originId", type, imported, resolver)
                .subscribe().withSubscriber(UniAssertSubscriber.create());
    }

    @Test
    void taxCodePresent_isUsedAsIsAndOriginIsIgnored() {
        InstitutionIdentity identity = resolve("abc123", "PDND_INFOCAMERE", InstitutionType.PRV, false, USER_FOUND)
                .assertCompleted().getItem();

        assertEquals("abc123", identity.taxCode());
    }

    @Test
    void personalInstitution_usesUserRegistryId() {
        InstitutionIdentity identity = resolve("RSSMRA80A01H501U", "SELC", InstitutionType.PRV_PF, false, USER_FOUND)
                .assertCompleted().getItem();

        assertEquals("user-id", identity.taxCode());
        assertEquals("user-id", identity.originId());
    }

    @Test
    void personalInstitution_userNotFound_returnsNull() {
        assertNull(resolve("RSSMRA80A01H501U", "SELC", InstitutionType.PRV_PF, false, USER_NOT_FOUND)
                .assertCompleted().getItem());
    }

    @Test
    void ivassWithoutTaxCode_usesOrigin() {
        InstitutionIdentity identity = resolve(null, "IVASS", InstitutionType.AS, false, USER_FOUND)
                .assertCompleted().getItem();

        assertNull(identity.taxCode());
        assertEquals("originId", identity.originId());
    }

    @Test
    void blankTaxCodeIsTreatedAsMissing() {
        resolve(" ", "SELC", InstitutionType.PA, false, USER_FOUND).assertFailedWith(InvalidRequestException.class);
        resolve("", "IVASS", InstitutionType.AS, false, USER_FOUND).assertCompleted();
    }

    @Test
    void missingTaxCodeWithOtherOrigin_fails() {
        for (String origin : new String[] {"SELC", "PDND_INFOCAMERE", "IPA", "ADE", null}) {
            resolve(null, origin, InstitutionType.PA, false, USER_FOUND).assertFailedWith(InvalidRequestException.class);
        }
    }

    @Test
    void importedIpaWithoutTaxCode_usesOrigin() {
        resolve(null, "IPA", InstitutionType.PA, true, USER_FOUND).assertCompleted();
        resolve(null, "SELC", InstitutionType.PA, true, USER_FOUND).assertFailedWith(InvalidRequestException.class);
    }
}
