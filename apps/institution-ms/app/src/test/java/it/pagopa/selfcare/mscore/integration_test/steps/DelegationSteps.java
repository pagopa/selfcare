package it.pagopa.selfcare.mscore.integration_test.steps;

import io.cucumber.datatable.DataTable;
import io.cucumber.java.After;
import io.cucumber.java.en.And;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.ExtractableResponse;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.cucumber.utils.SharedStepData;
import it.pagopa.selfcare.mscore.connector.dao.DelegationRepository;
import it.pagopa.selfcare.mscore.connector.dao.InstitutionRepository;
import it.pagopa.selfcare.mscore.connector.dao.model.DelegationEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.InstitutionEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.inner.OnboardingEntity;
import it.pagopa.selfcare.mscore.constant.DelegationState;
import it.pagopa.selfcare.mscore.constant.DelegationType;
import it.pagopa.selfcare.mscore.constant.Origin;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import org.junit.jupiter.api.Assertions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class DelegationSteps {

    private static final String TENANT_HEADER = "X-Tenant-Id";

    private final InstitutionRepository institutionRepository;
    private final DelegationRepository delegationRepository;
    private final MongoTemplate mongoTemplate;
    private final TenantContext tenantContext;
    private final SharedStepData sharedStepData;

    public DelegationSteps(InstitutionRepository institutionRepository,
                           DelegationRepository delegationRepository,
                           MongoTemplate mongoTemplate,
                           TenantContext tenantContext,
                           SharedStepData sharedStepData) {
        this.institutionRepository = institutionRepository;
        this.delegationRepository = delegationRepository;
        this.mongoTemplate = mongoTemplate;
        this.tenantContext = tenantContext;
        this.sharedStepData = sharedStepData;
    }

    private String mockInstitutionId1;
    private String mockInstitutionId2;
    private List<String> mockDelegations  = new ArrayList<>();
    private String mockDelegationId;

    @After("@RemovePairOfMockInstitutionAfterScenario")
    public void removePairOfMockInstitution() {
        Optional.ofNullable(mockInstitutionId1).ifPresent(institutionRepository::deleteById);
        Optional.ofNullable(mockInstitutionId2).ifPresent(institutionRepository::deleteById);
    }

    @After("@RemoveCreatedDelegationAfterScenario")
    public void removeCreatedDelegation() {
        Optional.ofNullable(mockInstitutionId1).ifPresent(id1 -> Optional.ofNullable(mockInstitutionId2).ifPresent(id2 -> {
            mongoTemplate.remove(new Query(Criteria.where("from").is(id1).and("to").is(id2)), DelegationEntity.class);
        }));
        Optional.ofNullable(mockDelegationId).ifPresent(delegationRepository::deleteById);
    }

    @After("@RemoveCreatedDelegationsAfterScenario")
    public void removeCreatedDelegations() {
      mockDelegations.forEach(delegationRepository::deleteById);
      mockDelegations.clear();
    }

    @And("A pair of mock institutions with id {string},{string} and taxcode {string},{string} with subunitCode {string},{string} with an onboarding on product {string} and isTest {string}, {string}")
    public void createPairOfMockInstitutionWithId(String id1, String id2, String taxCode1, String taxCode2, String subCode1, String subCode2, String productId, String isTest1, String isTest2) {
        final OnboardingEntity onboardingEntity = new OnboardingEntity();
        onboardingEntity.setProductId(productId);
        onboardingEntity.setInstitutionType(InstitutionType.PT);

        final InstitutionEntity entity1 = new InstitutionEntity();
        entity1.setId(id1);
        entity1.setTenantId(tenantContext.tenantId().orElseThrow());
        entity1.setOrigin(Origin.MOCK);
        entity1.setCreatedAt(OffsetDateTime.now());
        entity1.setUpdatedAt(OffsetDateTime.now());
        entity1.setTaxCode(taxCode1);
        entity1.setSubunitCode(subCode1);
        entity1.setOnboarding(List.of(onboardingEntity));
        entity1.setIsTest(Boolean.parseBoolean(isTest1));
        final InstitutionEntity savedEntity1 = institutionRepository.save(entity1);
        mockInstitutionId1 = savedEntity1.getId();

        final InstitutionEntity entity2 = new InstitutionEntity();
        entity2.setId(id2);
        entity2.setTenantId(tenantContext.tenantId().orElseThrow());
        entity2.setOrigin(Origin.MOCK);
        entity2.setCreatedAt(OffsetDateTime.now());
        entity2.setUpdatedAt(OffsetDateTime.now());
        entity2.setTaxCode(taxCode2);
        entity2.setSubunitCode(subCode2);
        entity2.setOnboarding(List.of(onboardingEntity));
        entity2.setIsTest(Boolean.parseBoolean(isTest2));
        final InstitutionEntity savedEntity2 = institutionRepository.save(entity2);
        mockInstitutionId2 = savedEntity2.getId();
    }

    @And("A mock delegation with id {string} of type {} with productId {string} for institution with id {string} and {string} with status {}")
    public void createMockDelegation(String delegationId, DelegationType delegationType, String productId, String id1, String id2, DelegationState status) {
        final InstitutionEntity fromInstitution = institutionRepository.findById(id1).orElseThrow();
        final InstitutionEntity toInstitution = institutionRepository.findById(id2).orElseThrow();
        final DelegationEntity delegation = new DelegationEntity();
        delegation.setId(delegationId);
        delegation.setTenantId(tenantContext.tenantId().orElseThrow());
        delegation.setFrom(fromInstitution.getId());
        delegation.setTo(toInstitution.getId());
        delegation.setInstitutionFromName("From Institution");
        delegation.setInstitutionFromRootName("From Root Institution");
        delegation.setInstitutionToName("To Institution");
        delegation.setFromTaxCode(fromInstitution.getTaxCode());
        delegation.setToTaxCode(toInstitution.getTaxCode());
        delegation.setFromType(fromInstitution.getOnboarding().stream().filter(onb -> productId.equals(onb.getProductId())).map(onb -> onb.getInstitutionType().name()).findFirst().orElse(null));
        delegation.setToType(toInstitution.getOnboarding().stream().filter(onb -> productId.equals(onb.getProductId())).map(onb -> onb.getInstitutionType().name()).findFirst().orElse(null));
        delegation.setProductId(productId);
        delegation.setStatus(status);
        if(status == DelegationState.DELETED){
            delegation.setClosedAt(OffsetDateTime.now());
        }
        delegation.setType(delegationType);
        final DelegationEntity savedDelegation = delegationRepository.save(delegation);
        mockDelegationId = savedDelegation.getId();
    }

    @And("A mock delegation with id {string} without real institutions")
    public void createMockDelegationWithoutRealInstitutions(String delegationId) {
        final DelegationEntity delegation = new DelegationEntity();
        delegation.setId(delegationId);
        delegation.setTenantId(tenantContext.tenantId().orElseThrow());
        delegation.setFrom("mockFrom");
        delegation.setTo("mockTo");
        delegation.setInstitutionFromName("From Institution");
        delegation.setInstitutionFromRootName("From Root Institution");
        delegation.setInstitutionToName("To Institution");
        delegation.setFromTaxCode("mockFromTaxCode");
        delegation.setToTaxCode("mockToTaxCode");
        delegation.setFromType(InstitutionType.PA.name());
        delegation.setToType(InstitutionType.GSP.name());
        delegation.setProductId("mockProductId");
        delegation.setStatus(DelegationState.ACTIVE);
        delegation.setType(DelegationType.PT);
        final DelegationEntity savedDelegation = delegationRepository.save(delegation);
        mockDelegationId = savedDelegation.getId();
    }

    @And("The delegation flag returned for institution {string} is {}")
    public void checkDelegationFlag(String institutionId, Boolean expectedValue) {
        final RequestSpecification request = RestAssured.given()
                .header("Authorization", "Bearer " + sharedStepData.getToken())
                .accept(ContentType.JSON);
        Optional.ofNullable(sharedStepData.getTenantId())
                .filter(tenantId -> !tenantId.isBlank())
                .ifPresent(tenantId -> request.header(TENANT_HEADER, tenantId));
        final ExtractableResponse<Response> response = request.get("/institutions/{id}", institutionId).then().extract();
        Assertions.assertEquals(200, response.statusCode());
        Assertions.assertEquals(expectedValue, response.jsonPath().getBoolean("delegation"));
    }

    @And("The institution {string} has the delegation flag set to {} on db")
    public void setDelegationFlagOnDb(String institutionId, Boolean value) {
        mongoTemplate.updateFirst(new Query(Criteria.where("_id").is(institutionId)),
                new Update().set("delegation", value), InstitutionEntity.class);
    }

    @And("The delegation flag stored on db for institution {string} is {}")
    public void checkStoredDelegationFlag(String institutionId, Boolean expectedValue) {
        final InstitutionEntity institution = institutionRepository.findById(institutionId).orElseThrow();
        Assertions.assertEquals(expectedValue, institution.isDelegation());
    }

    @And("The delegation with id {string} is in state {} and closedAt is not null on db")
    public void checkDelegationState(String delegationId, DelegationState delegationState) {
        final DelegationEntity delegation = delegationRepository.findById(delegationId).orElseThrow();
        Assertions.assertEquals(delegationState, delegation.getStatus());
        Assertions.assertNotNull(delegation.getClosedAt());
    }

    @And("The delegation with id {string} is in state {} and closedAt is null on db")
    public void checkDelegationStateWithoutClosedAt(String delegationId, DelegationState delegationState) {
        final DelegationEntity delegation = delegationRepository.findById(delegationId).orElseThrow();
        Assertions.assertEquals(delegationState, delegation.getStatus());
        Assertions.assertNull(delegation.getClosedAt());
    }

    @And("There is no delegation from institution {string} to institution {string} on db")
    public void checkNoDelegation(String institutionFromId, String institutionToId) {
        Assertions.assertFalse(mongoTemplate.exists(new Query(Criteria.where("from").is(institutionFromId).and("to").is(institutionToId)), DelegationEntity.class));
    }

    @And("The delegation from institution {string} to institution {string} for product {string} was saved to db successfully")
    public void checkCreatedDelegation(String institutionFromId, String institutionToId, String productId) {
        final InstitutionEntity fromInstitution = institutionRepository.findById(institutionFromId).orElseThrow();
        final InstitutionEntity toInstitution = institutionRepository.findById(institutionToId).orElseThrow();
        final DelegationEntity delegation = mongoTemplate.findOne(new Query(Criteria.where("from").is(institutionFromId).and("to").is(institutionToId)), DelegationEntity.class);
        OnboardingEntity onboardingTo = toInstitution.getOnboarding().stream().filter(onb -> onb.getProductId().equals(productId)).findFirst().orElseThrow();
        OnboardingEntity onboardingFrom = fromInstitution.getOnboarding().stream().filter(onb -> onb.getProductId().equals(productId)).findFirst().orElseThrow();
        Assertions.assertNotNull(delegation);
        Assertions.assertEquals(fromInstitution.getTaxCode(), delegation.getFromTaxCode());
        Assertions.assertEquals(toInstitution.getTaxCode(), delegation.getToTaxCode());
        Assertions.assertEquals(onboardingTo.getInstitutionType().name(), delegation.getFromType());
        Assertions.assertEquals(onboardingFrom.getInstitutionType().name(), delegation.getToType());
        Assertions.assertEquals(DelegationState.ACTIVE, delegation.getStatus());
        Assertions.assertNull(delegation.getClosedAt());
    }

  @And("The following mock delegations exist:")
  public void createMockDelegations(DataTable dataTable) {
    List<Map<String, String>> rows = dataTable.asMaps(String.class, String.class);

    for (Map<String, String> row : rows) {
      DelegationEntity delegation = new DelegationEntity();

      delegation.setId(row.get("id"));
      delegation.setTenantId(tenantContext.tenantId().orElseThrow());
      delegation.setCreatedAt(OffsetDateTime.parse(row.get("createdAt")));

      delegation.setFrom(row.get("from"));
      delegation.setTo(row.get("to"));

      delegation.setInstitutionFromName(row.getOrDefault("institutionFromName", "From Institution"));
      delegation.setInstitutionFromRootName(row.getOrDefault("institutionFromRootName", "From Root Institution"));
      delegation.setInstitutionToName(row.getOrDefault("institutionToName", "To Institution"));

      delegation.setFromTaxCode(row.get("fromTaxCode"));
      delegation.setToTaxCode(row.get("toTaxCode"));
      delegation.setFromType(row.get("fromType"));
      delegation.setToType(row.get("toType"));

      delegation.setProductId(row.get("productId"));
      delegation.setType(DelegationType.valueOf(row.get("type")));
      delegation.setStatus(DelegationState.valueOf(row.get("status")));

      mockDelegations.add(delegationRepository.save(delegation).getId());
    }

  }

}
