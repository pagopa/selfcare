package it.pagopa.selfcare.onboarding.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.InstitutionPaSubunitType;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.entity.registry.*;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.openapi.quarkus.party_registry_proxy_json.api.InfocamerePdndApi;
import org.openapi.quarkus.party_registry_proxy_json.api.InsuranceCompaniesApi;
import org.openapi.quarkus.party_registry_proxy_json.api.StationsApi;
import org.openapi.quarkus.party_registry_proxy_json.api.UoApi;

@QuarkusTest
class RegistryResourceProviderTest {

    @Inject
    RegistryResourceFactory registryResourceProvider;

    @InjectMock
    @RestClient
    org.openapi.quarkus.party_registry_proxy_json.api.InstitutionApi institutionApi;

    @InjectMock
    @RestClient
    UoApi uoApi;

    @InjectMock
    @RestClient
    InsuranceCompaniesApi insuranceCompaniesApi;

    @InjectMock
    @RestClient
    InfocamerePdndApi infocamerePdndApi;

    @InjectMock
    @RestClient
    StationsApi stationsApi;

    private static final String MANAGER_TAX_CODE = "managerTaxCode";

    private Onboarding createOnboarding(Origin origin) {
        Onboarding onboarding = new Onboarding();
        Institution institution = new Institution();
        institution.setOrigin(origin);
        onboarding.setInstitution(institution);
        return onboarding;
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = Origin.class, names = {"SELC", "MOCK", "UNKNOWN"})
    void givenOriginWithoutDedicatedRegistry_whenEffectiveOrigin_thenSelc(Origin origin) {
        assertEquals(Origin.SELC, RegistryResourceFactory.effectiveOrigin(origin));
    }

    @ParameterizedTest
    @EnumSource(value = Origin.class, names = {"IPA", "ANAC", "IVASS", "INFOCAMERE", "ADE", "PDND_INFOCAMERE"})
    void givenOriginWithDedicatedRegistry_whenEffectiveOrigin_thenSameOrigin(Origin origin) {
        assertEquals(origin, RegistryResourceFactory.effectiveOrigin(origin));
    }

    @Test
    void getRegistryIPA() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.IPA), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerIPA);
    }

    @Test
    void getRegistryTspUsesSelcAndSetsOriginFromTaxCode() {
        Onboarding onboarding = createOnboarding(Origin.SELC);
        onboarding.getInstitution().setInstitutionType(InstitutionType.TSP);
        onboarding.getInstitution().setTaxCode("TSP-TAX-CODE");

        RegistryManager<?> registryManager = registryResourceProvider.createAndRetrieveInstitution(onboarding, MANAGER_TAX_CODE);

        assertTrue(registryManager instanceof RegistryManagerSELC);
        assertEquals(Origin.SELC, onboarding.getInstitution().getOrigin());
        assertEquals("TSP-TAX-CODE", onboarding.getInstitution().getOriginId());
    }

    @Test
    void getRegistryIPAGps() {
        Onboarding onboarding = createOnboarding(Origin.IPA);
        onboarding.getInstitution().setInstitutionType(InstitutionType.GSP);
        RegistryManager<?> registryManager = registryResourceProvider.create(onboarding, MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerIPAGps);
    }

    @Test
    void getRegistryUO() {
        Onboarding onboarding = createOnboarding(Origin.IPA);
        onboarding.getInstitution().setSubunitType(InstitutionPaSubunitType.UO);
        RegistryManager<?> registryManager = registryResourceProvider.create(onboarding, MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerIPAUo);
    }

    @Test
    void getRegistryAOO() {
        Onboarding onboarding = createOnboarding(Origin.IPA);
        onboarding.getInstitution().setSubunitType(InstitutionPaSubunitType.AOO);
        RegistryManager<?> registryManager = registryResourceProvider.create(onboarding, MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerIPAAoo);
    }

    @Test
    void getRegistryIVASS() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.IVASS), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerIVASS);
    }

    @Test
    void getRegistryANAC() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.ANAC), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerANAC);
    }

    @Test
    void getRegistryPDNDInfocamere() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.PDND_INFOCAMERE), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerPDNDInfocamere);
    }

    @Test
    void getRegistryInfocamere() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.INFOCAMERE), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerInfocamere);
    }

    @Test
    void getRegistryADE() {
        RegistryManager<?> registryManager = registryResourceProvider.create(createOnboarding(Origin.ADE), MANAGER_TAX_CODE);
        assertTrue(registryManager instanceof RegistryManagerADE);
    }

}
