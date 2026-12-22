package it.pagopa.selfcare.onboarding.service.helper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import io.quarkus.mongodb.panache.reactive.ReactivePanacheQuery;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.helpers.test.UniAssertSubscriber;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.Origin;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.controller.request.UserRequest;
import it.pagopa.selfcare.onboarding.entity.Billing;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.InvalidRequestException;
import it.pagopa.selfcare.onboarding.exception.ResourceConflictException;
import it.pagopa.selfcare.onboarding.exception.ResourceNotFoundException;
import it.pagopa.selfcare.onboarding.repository.OnboardingRepository;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.util.ErrorMessage;
import jakarta.inject.Inject;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;
import org.openapi.quarkus.product_json.model.Features;
import org.openapi.quarkus.product_json.model.ProductResponse;

@QuarkusTest
class OnboardingValidationHelperTest {

    private static final String PRODUCT_ID = "prod-io";
    private static final String PARENT_PRODUCT_ID = "prod-parent";

    @Inject
    OnboardingValidationHelper helper;

    @InjectMock
    ProductService productService;

    @InjectMock
    OnboardingRepository onboardingRepository;

    @ParameterizedTest
    @CsvSource({
            "city, Roma, RM, IT, 058091",
            "county, Roma, ' ', IT, 058091",
            "country, Roma, RM, ' ', 058091",
            "istatCode, Roma, RM, IT, ' '"
    })
    void validateGeographicData_missingField_failsWith0055(
            String missingField, String city, String county, String country, String istatCode) {
        Institution institution = geographicInstitution(InstitutionType.GSP, Origin.SELC);
        institution.setCity("city".equals(missingField) ? null : city);
        institution.setCounty("county".equals(missingField) ? null : county);
        institution.setCountry("country".equals(missingField) ? null : country);
        institution.setIstatCode("istatCode".equals(missingField) ? null : istatCode);

        Throwable failure = helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals("0055", ex.getCode());
        assertEquals("Missing required institution fields: " + missingField, ex.getMessage());
    }

    @Test
    void validateGeographicData_partialAndWhitespaceFields_listsAllMissingFields() {
        Institution institution = geographicInstitution(InstitutionType.GSP, Origin.SELC);
        institution.setCity(" ");
        institution.setCounty(null);
        institution.setCountry("");
        institution.setIstatCode("058091");

        Throwable failure = helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals("Missing required institution fields: city, county, country", ex.getMessage());
    }

    @Test
    void validateGeographicData_completeData_succeeds() {
        Institution institution = geographicInstitution(InstitutionType.GSP, Origin.SELC);

        helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void validateGeographicData_nullOrigin_usesSelcAndRequiresData() {
        Institution institution = geographicInstitution(InstitutionType.GSP, null);
        institution.setIstatCode(null);

        helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = InstitutionType.class,
            names = {"PA", "PRV_PF"})
    void validateGeographicData_exemptInstitutionTypes_succeed(InstitutionType institutionType) {
        Institution institution = geographicInstitution(institutionType, Origin.SELC);
        institution.setCity(null);
        institution.setCounty(null);
        institution.setCountry(null);
        institution.setIstatCode(null);

        helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @ParameterizedTest
    @CsvSource({"IPA", "ANAC", "IVASS", "INFOCAMERE", "PDND_INFOCAMERE", "ADE"})
    void validateGeographicData_registryBackedOrigins_succeed(String origin) {
        Institution institution = geographicInstitution(InstitutionType.GSP, Origin.valueOf(origin));
        institution.setCity(null);
        institution.setCounty(null);
        institution.setCountry(null);
        institution.setIstatCode(null);

        helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @ParameterizedTest
    @CsvSource({"SELC", "MOCK", "UNKNOWN"})
    void validateGeographicData_selcEffectiveOrigins_requireData(String origin) {
        Institution institution = geographicInstitution(InstitutionType.GSP, Origin.valueOf(origin));
        institution.setCity(null);
        institution.setCounty(null);
        institution.setCountry(null);
        institution.setIstatCode(null);

        helper.validateGeographicData(institution)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed();
    }

    private static Institution geographicInstitution(InstitutionType institutionType, Origin origin) {
        Institution institution = new Institution();
        institution.setInstitutionType(institutionType);
        institution.setOrigin(origin);
        institution.setCity("Roma");
        institution.setCounty("RM");
        institution.setCountry("IT");
        institution.setIstatCode("058091");
        return institution;
    }

    @Test
    void verifySameUserManagerAndDelegate_flagTrue_skipsValidation() {
        // Even a colliding manager+delegate must NOT trigger any failure when the product
        // allows the same user in both roles.
        ProductResponse product = productWithFlag(true);
        List<UserRequest> users = List.of(
                user(PartyRole.MANAGER, "CF1", "same@example.com"),
                user(PartyRole.DELEGATE, "CF1", "same@example.com"));

        helper.verifySameUserManagerAndDelegate(users, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifySameUserManagerAndDelegate_noDuplicates_completesSuccessfully() {
        // Distinct taxCode AND distinct email → no duplicates → happy path.
        ProductResponse product = productWithFlag(false);
        List<UserRequest> users = List.of(
                user(PartyRole.MANAGER, "CF1", "manager@example.com"),
                user(PartyRole.DELEGATE, "CF2", "delegate@example.com"));

        helper.verifySameUserManagerAndDelegate(users, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifySameUserManagerAndDelegate_duplicateTaxCode_failsWithInvalidRequest() {
        // Same taxCode (email would trigger the same failure branch — one duplicate is enough).
        ProductResponse product = productWithFlag(false);
        List<UserRequest> users = List.of(
                user(PartyRole.MANAGER, "CF1", "manager@example.com"),
                user(PartyRole.DELEGATE, "CF1", "delegate@example.com"));

        Throwable failure = helper.verifySameUserManagerAndDelegate(users, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.MANAGER_AND_DELEGATE_SAME_USER.getCode(), ex.getCode());
    }

    // -------------------------------------------------------------------------
    // verifyRequiredRecipientCode
    // -------------------------------------------------------------------------

    @Test
    void verifyRequiredRecipientCode_notRequired_skipsValidation() {
        // Flag false → no check even if recipientCode is missing.
        ProductResponse product = productWithRequiredRecipientCode(false);
        Onboarding onboarding = onboardingWithRecipientCode(null);

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_nullFeatures_skipsValidation() {
        // No features at all → treated as not required → skipped.
        ProductResponse product = new ProductResponse();
        product.setProductId(PRODUCT_ID);
        Onboarding onboarding = onboardingWithRecipientCode(null);

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndPresent_completesSuccessfully() {
        // Flag true and recipientCode present → happy path.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode("REC123");

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndNull_failsWithInvalidRequest() {
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode(null);

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndBlank_failsWithInvalidRequest() {
        // Blank recipientCode is treated as missing.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode("   ");

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndNullBilling_failsWithInvalidRequest() {
        // No billing block at all → recipientCode considered missing.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = new Onboarding();

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndMissingForPT_skipsValidation() {
        // PT institutions never provide a recipient code → exempted even if the product requires it.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode(null, InstitutionType.PT);

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndNullBillingForPT_skipsValidation() {
        // PT without any billing block → still exempted.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = new Onboarding();
        onboarding.setInstitution(institution(InstitutionType.PT));

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndMissingForPA_failsWithInvalidRequest() {
        // Non-exempted institution type → the product flag is still enforced.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode(null, InstitutionType.PA);

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndMissingForTsp_failsWithInvalidRequest() {
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode(null, InstitutionType.TSP);

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndPresentForTsp_completesSuccessfully() {
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode("REC123", InstitutionType.TSP);

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_notRequiredForTsp_skipsValidation() {
        ProductResponse product = productWithRequiredRecipientCode(false);
        Onboarding onboarding = onboardingWithRecipientCode(null, InstitutionType.TSP);

        helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyRequiredRecipientCode_requiredAndMissingWithNullInstitutionType_failsWithInvalidRequest() {
        // Institution present but without type → not exempted.
        ProductResponse product = productWithRequiredRecipientCode(true);
        Onboarding onboarding = onboardingWithRecipientCode(null, null);

        Throwable failure = helper.verifyRequiredRecipientCode(onboarding, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        InvalidRequestException ex = assertInstanceOf(InvalidRequestException.class, failure);
        assertEquals(ErrorMessage.RECIPIENT_CODE_REQUIRED.getCode(), ex.getCode());
    }

    // -------------------------------------------------------------------------
    // Duplicate check with the compatibleInstitutionTypes matrix
    // -------------------------------------------------------------------------

    @Test
    void verifyAlreadyOnboarding_withoutParentAndActiveOnboardings_completesSuccessfully() {
        mockActiveOnboardings(java.util.stream.Stream.empty());

        helper.verifyAlreadyOnboarding(institutionWithTaxCode(), enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);

        Mockito.verify(onboardingRepository).find(Mockito.any(org.bson.Document.class));
    }

    @Test
    void verifyAlreadyOnboarding_withoutActiveParent_failsWithInvalidRequest() {
        mockActiveOnboardings(java.util.stream.Stream.empty());

        Throwable failure = helper.verifyAlreadyOnboarding(
                        institutionWithTaxCode(), enabledProduct(PARENT_PRODUCT_ID), enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        assertInstanceOf(InvalidRequestException.class, failure);
    }

    @Test
    void verifyAlreadyOnboarding_withActiveParentAndCompatibleProduct_succeeds() {
        ProductResponse product = enabledProduct(PRODUCT_ID);
        product.setCompatibleInstitutionTypes(List.of(List.of(
                org.openapi.quarkus.product_json.model.InstitutionType.PSP,
                org.openapi.quarkus.product_json.model.InstitutionType.TSP)));
        product.setParentId(PARENT_PRODUCT_ID);
        Mockito.when(productService.getValidProduct(PARENT_PRODUCT_ID))
                .thenReturn(Uni.createFrom().item(enabledProduct(PARENT_PRODUCT_ID)));
        mockActiveOnboardings("PSP");

        helper.verifyAlreadyOnboarding(institutionWithType(InstitutionType.TSP), product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyAlreadyOnboarding_appliesCompatibilityMatrix() {
        ProductResponse product = enabledProduct(PRODUCT_ID);
        product.setCompatibleInstitutionTypes(List.of(List.of(
                org.openapi.quarkus.product_json.model.InstitutionType.PSP,
                org.openapi.quarkus.product_json.model.InstitutionType.TSP)));
        mockActiveOnboardings("PSP");

        helper.verifyAlreadyOnboarding(institutionWithType(InstitutionType.TSP), null, product)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);
    }

    @Test
    void verifyAlreadyOnboarding_withBlockingActiveOnboarding_failsWithConflict() {
        mockActiveOnboardings("PSP");

        Throwable failure = helper.verifyAlreadyOnboarding(
                        institutionWithType(InstitutionType.TSP), null, enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        assertInstanceOf(ResourceConflictException.class, failure);
    }

    @Test
    void resolveParentProduct_withMissingResolvedParent_returnsNull() {
        ProductResponse child = enabledProduct(PRODUCT_ID);
        child.setParentId(PARENT_PRODUCT_ID);
        Mockito.when(productService.getValidProduct(PARENT_PRODUCT_ID)).thenReturn(Uni.createFrom().nullItem());

        helper.resolveParentProduct(child)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted()
                .assertItem(null);

        Mockito.verify(productService).getValidProduct(PARENT_PRODUCT_ID);
    }


    @ParameterizedTest
    @CsvSource(value = {
            "NONE,PSP,TSP,1",
            "PSP-TSP,PSP,TSP,0",
            "PSP-TSP,PSP,PSP,1",
            "PSP-TSP,PSP|TSP,PSP,2",
            "PSP-TSP,PSP|TSP,PA,2",
            "PSP-TSP,NIL,TSP,1",
            "PSP-TSP,PSP,NIL,1"
    }, nullValues = "NIL")
    void findBlockingOnboardings_appliesCompatibilityMatrix(
            String matrix, String activeTypes, String requestedType, int blocking) {
        ProductResponse product = productWithFlag(false);
        product.setCompatibleInstitutionTypes(List.of(java.util.Arrays.stream(matrix.split("-"))
                .filter(type -> !"NONE".equals(type))
                .map(org.openapi.quarkus.product_json.model.InstitutionType::valueOf)
                .toList()));
        Mockito.when(productService.getProduct(PRODUCT_ID)).thenReturn(Uni.createFrom().item(product));
        mockActiveOnboardings(activeTypes == null ? "NULL" : activeTypes);

        List<?> result = findBlocking(requestedType == null ? null : InstitutionType.valueOf(requestedType));

        assertEquals(blocking, result.size());
        Mockito.verify(productService, Mockito.times(requestedType == null ? 0 : 1)).getProduct(PRODUCT_ID);
    }

    @Test
    void findBlockingOnboardings_withoutActiveOnboardingsDoesNotLoadProduct() {
        mockActiveOnboardings(java.util.stream.Stream.empty());

        assertEquals(0, findBlocking(InstitutionType.TSP).size());
        Mockito.verifyNoInteractions(productService);
    }

    @Test
    void findBlockingOnboardings_withUnknownProductBlocksEveryActiveOnboarding() {
        Mockito.when(productService.getProduct(PRODUCT_ID))
                .thenReturn(Uni.createFrom().failure(new ResourceNotFoundException("not found")));
        mockActiveOnboardings("PSP");

        assertEquals(1, findBlocking(InstitutionType.TSP).size());
    }

    @Test
    void verifyAlreadyOnboarding_sameTaxCodeAndTypeWithDifferentOrigin_failsWithConflict() {
        mockActiveOnboardings("PRV");
        Institution institution = institutionWithType(InstitutionType.PRV);
        institution.setOrigin(Origin.PDND_INFOCAMERE);
        institution.setOriginId("other-origin-id");

        Throwable failure = helper.verifyAlreadyOnboarding(institution, null, enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailed()
                .getFailure();

        assertInstanceOf(ResourceConflictException.class, failure);
    }

    @Test
    void verifyAlreadyOnboarding_withoutTaxCodeAndNotIvass_failsWithInvalidRequest() {
        Institution institution = institution(InstitutionType.PA);
        institution.setOrigin(Origin.SELC);

        helper.verifyAlreadyOnboarding(institution, null, enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
    }

    @Test
    void verifyAlreadyOnboarding_ivassWithoutTaxCode_isUnchanged() {
        mockActiveOnboardings(java.util.stream.Stream.empty());
        Institution institution = institution(InstitutionType.AS);
        institution.setOrigin(Origin.IVASS);
        institution.setOriginId("ivass-id");

        helper.verifyAlreadyOnboarding(institution, null, enabledProduct(PRODUCT_ID))
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertCompleted();
    }

    @Test
    void findBlockingOnboardings_withoutTaxCodeAndNotIvass_failsWithInvalidRequest() {
        helper.findBlockingOnboardings(null, null, "SELC", null,
                        it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED, PRODUCT_ID, InstitutionType.PA)
                .subscribe().withSubscriber(UniAssertSubscriber.create())
                .assertFailedWith(InvalidRequestException.class);
    }

    private List<?> findBlocking(InstitutionType requestedType) {
        return helper.findBlockingOnboardings("taxCode", null, null, null,
                        it.pagopa.selfcare.onboarding.common.OnboardingStatus.COMPLETED, PRODUCT_ID, requestedType)
                .await().indefinitely();
    }

    private void mockActiveOnboardings(String activeTypes) {
        mockActiveOnboardings(java.util.Arrays.stream(activeTypes.split("\\|"))
                .map(type -> {
                    Onboarding onboarding = new Onboarding();
                    onboarding.setInstitution(
                            institution("NULL".equals(type) ? null : InstitutionType.valueOf(type)));
                    return onboarding;
                }));
    }

    private void mockActiveOnboardings(java.util.stream.Stream<Onboarding> activeOnboardings) {
        Onboarding[] active = activeOnboardings.toArray(Onboarding[]::new);
        ReactivePanacheQuery<?> query = Mockito.mock(ReactivePanacheQuery.class);
        Mockito.doReturn(Multi.createFrom().items(active)).when(query).stream();
        Mockito.doReturn(query).when(onboardingRepository).find(Mockito.any(org.bson.Document.class));
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static ProductResponse productWithFlag(boolean allow) {
        Features features = new Features();
        features.setAllowSameUserManagerAndDelegate(allow);
        ProductResponse product = new ProductResponse();
        product.setProductId(PRODUCT_ID);
        product.setFeatures(features);
        return product;
    }

    private static ProductResponse enabledProduct(String productId) {
        Features features = new Features();
        features.setEnabled(true);
        ProductResponse product = new ProductResponse();
        product.setProductId(productId);
        product.setFeatures(features);
        return product;
    }

    private static Institution institutionWithTaxCode() {
        return institutionWithType(InstitutionType.PSP);
    }

    private static Institution institutionWithType(InstitutionType institutionType) {
        Institution institution = institution(institutionType);
        institution.setTaxCode("taxCode");
        return institution;
    }

    private static ProductResponse productWithRequiredRecipientCode(boolean required) {
        Features features = new Features();
        features.setRequiredRecipientCode(required);
        ProductResponse product = new ProductResponse();
        product.setProductId(PRODUCT_ID);
        product.setFeatures(features);
        return product;
    }

    private static Onboarding onboardingWithRecipientCode(String recipientCode) {
        Billing billing = new Billing();
        billing.setRecipientCode(recipientCode);
        Onboarding onboarding = new Onboarding();
        onboarding.setBilling(billing);
        return onboarding;
    }

    private static Onboarding onboardingWithRecipientCode(String recipientCode, InstitutionType institutionType) {
        Onboarding onboarding = onboardingWithRecipientCode(recipientCode);
        onboarding.setInstitution(institution(institutionType));
        return onboarding;
    }

    private static Institution institution(InstitutionType institutionType) {
        Institution institution = new Institution();
        institution.setInstitutionType(institutionType);
        return institution;
    }

    private static UserRequest user(PartyRole role, String taxCode, String email) {
        return UserRequest.builder()
                .role(role)
                .taxCode(taxCode)
                .email(email)
                .name("name-" + taxCode)
                .surname("surname-" + taxCode)
                .build();
    }
}

