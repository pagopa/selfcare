package it.pagopa.selfcare.onboarding.entity.registry;

import static it.pagopa.selfcare.onboarding.common.ProductId.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static it.pagopa.selfcare.onboarding.entity.registry.BaseRegistryManager.BILLING_OR_RECIPIENT_CODE_REQUIRED;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.entity.Billing;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.junit.jupiter.api.Test;
import org.openapi.quarkus.party_registry_proxy_json.api.UoApi;

class RegistryManagerIPAUoTest {

    @Test
    void givenNoBillingAndNoRecipientCode_whenCustomValidation_thenThrowInvalidRequestException() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_IO_PREMIUM.getValue());
        onboarding.setBilling(null);
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, mock(UoApi.class));

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        assertThrows(InvalidRequestException.class, () -> result.await().indefinitely());
    }

    @Test
    void givenIoPremiumWithNotAllowedPricingPlan_whenCustomValidation_thenThrowInvalidRequestException() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_IO_PREMIUM.getValue());
        onboarding.setPricingPlan("C1");
        onboarding.getInstitution().setImported(true);
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, mock(UoApi.class));

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        assertThrows(InvalidRequestException.class, () -> result.await().indefinitely());
    }

    @Test
    void givenIoProductWithValidData_whenCustomValidation_thenReturnOnboarding() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_IO.getValue());
        onboarding.setPricingPlan("C0");
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, mock(UoApi.class));

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        assertEquals(onboarding, result.await().indefinitely());
    }

    @Test
    void givenCEDProductWithoutRecipientCode_whenCustomValidation_thenReturnOnboarding() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_CED.getValue());
        onboarding.setBilling(null);
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, mock(UoApi.class));

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        assertEquals(onboarding, result.await().indefinitely());
    }

    @Test
    void givenPaWithBlankRecipientCodeOnProductNotRequiringIt_whenCustomValidation_thenSkipUoLookup() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_INTEROP.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        onboarding.getBilling().setRecipientCode("");
        UoApi uoApi = mock(UoApi.class);
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, uoApi);

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        assertEquals(onboarding, result.await().indefinitely());
        verifyNoInteractions(uoApi);
    }

    @Test
    void givenPaWithBlankRecipientCodeOnProductRequiringIt_whenCustomValidation_thenThrowInvalidRequestException() {
        // given
        Onboarding onboarding = buildBaseOnboarding();
        onboarding.setProductId(PROD_PAGOPA.getValue());
        onboarding.getInstitution().setInstitutionType(InstitutionType.PA);
        onboarding.getBilling().setRecipientCode("  ");
        UoApi uoApi = mock(UoApi.class);
        RegistryManagerIPAUo registryManager = new RegistryManagerIPAUo(onboarding, uoApi);

        // when
        Uni<Onboarding> result = registryManager.customValidation(mock(ProductResponse.class));

        // then
        InvalidRequestException exception = assertThrows(InvalidRequestException.class, () -> result.await().indefinitely());
        assertEquals(BILLING_OR_RECIPIENT_CODE_REQUIRED, exception.getMessage());
        verifyNoInteractions(uoApi);
    }

    private Onboarding buildBaseOnboarding() {
        Institution institution = new Institution();
        institution.setInstitutionType(InstitutionType.PSP);
        institution.setTaxCode("12345678901");
        institution.setImported(false);

        Billing billing = new Billing();
        billing.setRecipientCode("ABC1234");

        Onboarding onboarding = new Onboarding();
        onboarding.setInstitution(institution);
        onboarding.setBilling(billing);
        onboarding.setPricingPlan("C0");
        return onboarding;
    }
}
