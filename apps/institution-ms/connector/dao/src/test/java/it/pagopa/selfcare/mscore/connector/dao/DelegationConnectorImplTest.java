package it.pagopa.selfcare.mscore.connector.dao;

import it.pagopa.selfcare.mscore.connector.dao.model.DelegationEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.DelegationInstitutionEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.DelegationPageEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.InstitutionEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.mapper.DelegationEntityMapper;
import it.pagopa.selfcare.mscore.connector.dao.model.mapper.DelegationEntityMapperImpl;
import it.pagopa.selfcare.mscore.constant.DelegationState;
import it.pagopa.selfcare.mscore.constant.DelegationType;
import it.pagopa.selfcare.mscore.constant.Order;
import it.pagopa.selfcare.mscore.exception.MsCoreException;
import it.pagopa.selfcare.mscore.model.delegation.*;
import it.pagopa.selfcare.mscore.model.institution.Institution;
import org.bson.Document;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.Answer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.test.context.ContextConfiguration;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static it.pagopa.selfcare.mscore.constant.GenericError.CREATE_DELEGATION_ERROR;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.lenient;

@ContextConfiguration(classes = {DelegationConnectorImpl.class})
@ExtendWith(MockitoExtension.class)
class DelegationConnectorImplTest {

    public static final int PAGE_SIZE = 0;
    public static final int MAX_PAGE_SIZE = 100;
    private static final Document VISIBLE_TYPES_FILTER = new Document("$in", DelegationType.VISIBLE_TYPES);
    static Institution dummyInstitution;

    static {
        dummyInstitution = new Institution();
        dummyInstitution.setTaxCode("taxCode");
    }

    @InjectMocks
    private DelegationConnectorImpl delegationConnectorImpl;

    @Mock
    private DelegationRepository delegationRepository;

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private TenantAwareEntityWriter entityWriter;

    @Mock
    private TenantOwnershipPolicy ownershipPolicy;

    @Captor
    private ArgumentCaptor<org.springframework.data.mongodb.core.query.Query> queryCaptor;

    @BeforeEach
    void configureOwnershipPolicy() {
        lenient().when(ownershipPolicy.and(any(Criteria.class))).thenAnswer(invocation ->
                new Criteria().andOperator(
                        invocation.getArgument(0),
                        Criteria.where("tenantId").is("AR")));
        lenient().when(ownershipPolicy.criteria("institution.tenantId"))
                .thenReturn(Criteria.where("institution.tenantId").is("AR"));
    }

    @Spy
    private DelegationEntityMapper delegationMapper = new DelegationEntityMapperImpl();

    @Test
    void testSaveDelegation() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setType(DelegationType.PT);
        delegationEntity.setIsTest(true);
        when(entityWriter.replace(anyString(), any(DelegationEntity.class),
                Mockito.eq(DelegationEntity.class), any()))
                .thenAnswer(assignTenantAndReturn());
        Delegation toSave = new Delegation();
        toSave.setId("id");
        toSave.setType(DelegationType.PT);
        toSave.setIsTest(true);
        Delegation response = delegationConnectorImpl.save(toSave);
        assertNotNull(response);
        assertNotNull(response.getId());
        assertEquals(response.getId(), delegationEntity.getId());
        assertEquals(response.getType(), delegationEntity.getType());
        assertEquals(response.getIsTest(), delegationEntity.getIsTest());
        ArgumentCaptor<DelegationEntity> savedEntity =
                ArgumentCaptor.forClass(DelegationEntity.class);
        verify(entityWriter).replace(anyString(), savedEntity.capture(),
                Mockito.eq(DelegationEntity.class), any());
        assertEquals("AR", savedEntity.getValue().getTenantId());
    }

    @Test
    void testSaveDelegationWithError() {
        when(entityWriter.replace(anyString(), any(DelegationEntity.class),
                Mockito.eq(DelegationEntity.class), any()))
                .thenThrow(new MsCoreException(CREATE_DELEGATION_ERROR.getMessage(), CREATE_DELEGATION_ERROR.getCode()));
        assertThrows(MsCoreException.class, () -> delegationConnectorImpl.save(new Delegation()));
        verify(entityWriter).replace(anyString(), any(DelegationEntity.class),
                Mockito.eq(DelegationEntity.class), any());
    }

    private Answer<DelegationEntity> assignTenantAndReturn() {
        return invocation -> {
            DelegationEntity entity = invocation.getArgument(1);
            java.util.function.BiConsumer<DelegationEntity, String> tenantIdSetter =
                    invocation.getArgument(3);
            tenantIdSetter.accept(entity, "AR");
            return entity;
        };
    }

    @Test
    void testCheckIfExists() {
        Delegation delegation = new Delegation();
        delegation.setTo("to");
        delegation.setFrom("from");
        delegation.setType(DelegationType.PT);
        delegation.setProductId("prod");
        delegation.setStatus(DelegationState.DELETED);
        when(delegationRepository.find(any(org.springframework.data.mongodb.core.query.Query.class),
                Mockito.eq(DelegationEntity.class))).thenReturn(List.of(new DelegationEntity()));
        boolean response = delegationConnectorImpl.checkIfExistsWithStatus(delegation, DelegationState.DELETED);
        assertTrue(response);
        verify(delegationRepository).find(queryCaptor.capture(), Mockito.eq(DelegationEntity.class));
        Document criteria = queryCaptor.getValue().getQueryObject();
        assertEquals("from", criteria.getString("from"));
        assertEquals("to", criteria.getString("to"));
        assertEquals("prod", criteria.getString("productId"));
    }

    @Test
    void checkIfActiveExistsToAnotherInstitution() {
        Delegation delegation = new Delegation();
        delegation.setFrom("from");
        delegation.setTo("to");
        delegation.setProductId("prod");
        delegation.setType(DelegationType.MEMBERSHIP);
        when(mongoTemplate.exists(any(org.springframework.data.mongodb.core.query.Query.class), eq(DelegationEntity.class)))
                .thenReturn(true);

        assertTrue(delegationConnectorImpl.checkIfActiveExistsToAnotherInstitution(delegation));

        verify(mongoTemplate).exists(queryCaptor.capture(), eq(DelegationEntity.class));
        Document criteria = queryCaptor.getValue().getQueryObject();
        assertEquals("from", criteria.getString("from"));
        assertEquals(new Document("$ne", "to"), criteria.get("to"));
        assertEquals("prod", criteria.getString("productId"));
        assertEquals(DelegationType.MEMBERSHIP, criteria.get("type"));
        assertEquals(DelegationState.ACTIVE, criteria.get("status"));
    }

    @Test
    void find_shouldGetData() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setProductId("productId");
        delegationEntity.setType(DelegationType.PT);
        delegationEntity.setTo("To");
        delegationEntity.setFrom("From");
        delegationEntity.setInstitutionFromName("setInstitutionFromName");
        delegationEntity.setInstitutionFromRootName("setInstitutionFromRootName");

        List<DelegationEntity> delegationEntities = List.of(delegationEntity);
        Page<DelegationEntity> delegationEntityPage = new PageImpl<>(delegationEntities);
        //When

        doReturn(delegationEntityPage)
                .when(delegationRepository)
                .find(any(), any(), any());

        List<Delegation> response = delegationConnectorImpl.find(delegationEntity.getFrom(),
                delegationEntity.getTo(), delegationEntity.getProductId(), null, null, Order.NONE, PAGE_SIZE, MAX_PAGE_SIZE);

        //Then
        verify(delegationRepository).find(queryCaptor.capture(), any(Pageable.class), eq(DelegationEntity.class));
        assertTrue(valuesOf(queryCaptor.getValue().getQueryObject(), "type").contains(VISIBLE_TYPES_FILTER));
        assertNotNull(response);
        assertFalse(response.isEmpty());
        Delegation actual = response.get(0);

        assertEquals(actual.getId(), delegationEntity.getId());
        assertEquals(actual.getType(), delegationEntity.getType());
        assertEquals(actual.getProductId(), delegationEntity.getProductId());
        assertEquals(actual.getTo(), delegationEntity.getTo());
        assertEquals(actual.getFrom(), delegationEntity.getFrom());
        assertEquals(actual.getInstitutionFromName(), delegationEntity.getInstitutionFromName());
        assertEquals(actual.getInstitutionFromRootName(), delegationEntity.getInstitutionFromRootName());
        assertEquals(actual.getToTaxCode(), delegationEntity.getToTaxCode());
        assertEquals(actual.getFromTaxCode(), delegationEntity.getFromTaxCode());
    }

    @Test
    void findByIdAndModifyStatus() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setStatus(DelegationState.ACTIVE);
        when(delegationRepository.findAndModify(any(), any(), any(), any())).thenReturn(delegationEntity);
        Delegation delegation = delegationConnectorImpl.findByIdAndModifyStatus(delegationEntity.getId(), DelegationState.DELETED);
        assertNotNull(delegation);
        assertEquals(delegation.getId(), delegationEntity.getId());
    }

    @Test
    void findByIdAndModifyStatus_whenDeleted_shouldSetClosedAt() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setStatus(DelegationState.ACTIVE);
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);

        when(delegationRepository.findAndModify(any(), updateCaptor.capture(), any(), any()))
                .thenReturn(delegationEntity);

        delegationConnectorImpl.findByIdAndModifyStatus(delegationEntity.getId(), DelegationState.DELETED);

        Update update = updateCaptor.getValue();

        Document updateDoc = update.getUpdateObject();

        assertTrue(update.modifies(DelegationEntity.Fields.closedAt.name()));
        assertTrue(updateDoc.containsKey("$set"));
        Document setDoc = (Document) updateDoc.get("$set");
        assertTrue(setDoc.containsKey(DelegationEntity.Fields.closedAt.name()));
        assertNotNull(setDoc.get(DelegationEntity.Fields.closedAt.name()));
        verify(delegationRepository).findAndModify(
                queryCaptor.capture(), any(), any(), Mockito.eq(DelegationEntity.class));
        assertEquals("id", queryCaptor.getValue().getQueryObject().getString("id"));
    }

    @Test
    void findByIdAndModifyStatus_whenActivated_shouldSetClosedAtToNull() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setStatus(DelegationState.DELETED);
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);

        when(delegationRepository.findAndModify(any(), updateCaptor.capture(), any(), any()))
                .thenReturn(delegationEntity);

        delegationConnectorImpl.findByIdAndModifyStatus("id", DelegationState.ACTIVE);

        Update update = updateCaptor.getValue();

        Document updateDoc = update.getUpdateObject();

        assertTrue(update.modifies(DelegationEntity.Fields.closedAt.name()));
        assertTrue(updateDoc.containsKey("$set"));
        Document setDoc = (Document) updateDoc.get("$set");
        assertTrue(setDoc.containsKey(DelegationEntity.Fields.closedAt.name()));
        assertNull(setDoc.get(DelegationEntity.Fields.closedAt.name()));
        verify(delegationRepository).findAndModify(
                queryCaptor.capture(), any(), any(), Mockito.eq(DelegationEntity.class));
        assertEquals("id", queryCaptor.getValue().getQueryObject().getString("id"));
    }

    @Test
    void checkIfDelegationsAreActive_true() {
        when(delegationRepository.find(any(org.springframework.data.mongodb.core.query.Query.class),
                Mockito.eq(DelegationEntity.class))).thenReturn(List.of(new DelegationEntity()));
        boolean response = delegationConnectorImpl.checkIfDelegationsAreActive("id");
        assertTrue(response);
        verify(delegationRepository).find(queryCaptor.capture(), Mockito.eq(DelegationEntity.class));
        assertEquals("id", queryCaptor.getValue().getQueryObject().getString("to"));
    }

    @Test
    void checkIfDelegationsAreActive_false() {
        when(delegationRepository.find(any(org.springframework.data.mongodb.core.query.Query.class),
                Mockito.eq(DelegationEntity.class))).thenReturn(Collections.emptyList());
        boolean response = delegationConnectorImpl.checkIfDelegationsAreActive("id");
        assertFalse(response);
    }

    @Test
    void findInstitutionIdsWithActiveDelegations() {
        when(mongoTemplate.findDistinct(any(org.springframework.data.mongodb.core.query.Query.class), eq("to"),
                eq(DelegationEntity.class), eq(String.class))).thenReturn(List.of("id1"));

        Set<String> result = delegationConnectorImpl.findInstitutionIdsWithActiveDelegations(List.of("id1", "id2"));

        assertEquals(Set.of("id1"), result);
        verify(mongoTemplate).findDistinct(queryCaptor.capture(), eq("to"), eq(DelegationEntity.class), eq(String.class));
        Document query = queryCaptor.getValue().getQueryObject();
        assertTrue(valuesOf(query, "to").contains(new Document("$in", List.of("id1", "id2"))));
        assertTrue(valuesOf(query, "status").contains(DelegationState.ACTIVE));
        assertTrue(valuesOf(query, "type").contains(VISIBLE_TYPES_FILTER));
        assertTrue(valuesOf(query, "tenantId").contains("AR"));
    }

    @Test
    void findInstitutionIdsWithActiveDelegations_withoutIds() {
        assertTrue(delegationConnectorImpl.findInstitutionIdsWithActiveDelegations(List.of()).isEmpty());
        assertTrue(delegationConnectorImpl.findInstitutionIdsWithActiveDelegations(null).isEmpty());
        verifyNoInteractions(mongoTemplate);
    }


    @Test
    void find_shouldGetDataPaginated() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setProductId("productId");
        delegationEntity.setType(DelegationType.PT);
        delegationEntity.setTo("To");
        delegationEntity.setFrom("From");
        delegationEntity.setInstitutionFromName("setInstitutionFromName");
        delegationEntity.setInstitutionFromRootName("setInstitutionFromRootName");

        List<DelegationEntity> delegationEntities = List.of(delegationEntity);
        Page<DelegationEntity> delegationEntityPage = new PageImpl<>(delegationEntities);

        //When
        doReturn(delegationEntityPage)
                .when(delegationRepository)
                .find(any(), any(), any());

        List<Delegation> response = delegationConnectorImpl.find(null, delegationEntity.getTo(), "productId",
                null, null, Order.NONE, 0, 1);

        //Then
        assertNotNull(response);
        assertFalse(response.isEmpty());
        assertEquals(1, response.size());

        Delegation actual = response.get(0);

        assertEquals(actual.getId(), delegationEntity.getId());
        assertEquals(actual.getType(), delegationEntity.getType());
        assertEquals(actual.getProductId(), delegationEntity.getProductId());
        assertEquals(actual.getTo(), delegationEntity.getTo());
        assertEquals(actual.getFrom(), delegationEntity.getFrom());
        assertEquals(actual.getFromTaxCode(), delegationEntity.getFromTaxCode());
        assertEquals(actual.getToTaxCode(), delegationEntity.getToTaxCode());

    }

    @Test
    void findAndActivate_shouldUpdateInstitutionNamesAndSetIsTest() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setFrom("from");
        delegationEntity.setTo("to");
        delegationEntity.setProductId("prod-io");
        delegationEntity.setType(DelegationType.PT);
        delegationEntity.setStatus(DelegationState.ACTIVE);
        delegationEntity.setIsTest(true);
        Delegation requestedDelegation = delegationMapper.convertToDelegation(delegationEntity);
        requestedDelegation.setInstitutionFromName("Updated From Institution");
        requestedDelegation.setInstitutionToName("Updated To Institution");
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        when(delegationRepository.findAndModify(any(), updateCaptor.capture(), any(), any())).thenReturn(delegationEntity);
        Delegation delegation = delegationConnectorImpl.findAndActivate(requestedDelegation);
        Update update = updateCaptor.getValue();
        Document updateDoc = update.getUpdateObject();

        assertTrue(updateDoc.containsKey("$set"));
        Document setDoc = (Document) updateDoc.get("$set");
        assertEquals("Updated From Institution", setDoc.getString(DelegationEntity.Fields.institutionFromName.name()));
        assertEquals("Updated To Institution", setDoc.getString(DelegationEntity.Fields.institutionToName.name()));
        assertTrue(setDoc.containsKey(DelegationEntity.Fields.isTest.name()));
        assertNotNull(setDoc.get(DelegationEntity.Fields.isTest.name()));
        assertEquals(delegationEntity.getIsTest(), setDoc.get(DelegationEntity.Fields.isTest.name()));
        assertNotNull(delegation);
        assertEquals(delegation.getId(), delegationEntity.getId());
        assertEquals(delegation.getIsTest(), delegationEntity.getIsTest());
        verify(delegationRepository).findAndModify(
                queryCaptor.capture(), any(), any(), Mockito.eq(DelegationEntity.class));
        assertEquals("from", queryCaptor.getValue().getQueryObject().getString("from"));
        assertEquals("to", queryCaptor.getValue().getQueryObject().getString("to"));
        assertEquals("prod-io", queryCaptor.getValue().getQueryObject().getString("productId"));
        assertEquals(DelegationType.PT, queryCaptor.getValue().getQueryObject().get("type"));
    }

    @Test
    void findAndActivate_shouldNotSetIsTest() {
        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setFrom("from");
        delegationEntity.setTo("to");
        delegationEntity.setProductId("prod-io");
        delegationEntity.setType(DelegationType.EA);
        delegationEntity.setStatus(DelegationState.ACTIVE);
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        when(delegationRepository.findAndModify(any(), updateCaptor.capture(), any(), any())).thenReturn(delegationEntity);
        Delegation delegation = delegationConnectorImpl.findAndActivate(delegationMapper.convertToDelegation(delegationEntity));
        Update update = updateCaptor.getValue();
        Document updateDoc = update.getUpdateObject();

        assertTrue(updateDoc.containsKey("$set"));
        Document setDoc = (Document) updateDoc.get("$set");
        assertFalse(setDoc.containsKey(DelegationEntity.Fields.isTest.name()));
        assertNull(setDoc.get(DelegationEntity.Fields.isTest.name()));
        assertNotNull(delegation);
        assertEquals(delegation.getId(), delegationEntity.getId());
        verify(delegationRepository).findAndModify(
                queryCaptor.capture(), any(), any(), Mockito.eq(DelegationEntity.class));
        assertEquals("from", queryCaptor.getValue().getQueryObject().getString("from"));
        assertEquals("to", queryCaptor.getValue().getQueryObject().getString("to"));
        assertEquals(DelegationType.EA, queryCaptor.getValue().getQueryObject().get("type"));
    }

    @Test
    void findAndCount_shouldGetData() {
        lenient().when(ownershipPolicy.and(any(Criteria.class))).thenAnswer(invocation ->
                new Criteria().andOperator(
                        invocation.getArgument(0),
                        Criteria.where("tenantId").is("AR")));

        DelegationEntity delegationEntity = new DelegationEntity();
        delegationEntity.setId("id");
        delegationEntity.setProductId("productId");
        delegationEntity.setType(DelegationType.PT);
        delegationEntity.setTo("To");
        delegationEntity.setFrom("From");
        delegationEntity.setInstitutionFromName("setInstitutionFromName");
        delegationEntity.setInstitutionFromRootName("setInstitutionFromRootName");


        List<DelegationEntity> delegationEntities = List.of(delegationEntity);
        Page<DelegationEntity> delegationEntityPage = new PageImpl<>(delegationEntities);

        Pageable pageable = PageRequest.of(PAGE_SIZE, MAX_PAGE_SIZE);
        Page<Delegation> result = PageableExecutionUtils.getPage(List.of(new Delegation()), pageable, () -> 1L);
        PageInfo expectedPageInfo = new PageInfo(result.getSize(), result.getNumber(), result.getTotalElements(), result.getTotalPages());

        //When

        doReturn(delegationEntityPage)
                .when(delegationRepository)
                .find(any(), any(), any());

        doReturn(1L)
                .when(mongoTemplate)
                .count(any(), eq(DelegationEntity.class));

        DelegationWithPagination response = delegationConnectorImpl.findAndCount(createDelegationParameters(delegationEntity.getFrom(),
                delegationEntity.getTo(), delegationEntity.getProductId(), null, null, Order.NONE, PAGE_SIZE, MAX_PAGE_SIZE));
        verify(mongoTemplate).count(queryCaptor.capture(), eq(DelegationEntity.class));
        Document countQuery = queryCaptor.getValue().getQueryObject();
        assertTrue(valuesOf(countQuery, "tenantId").contains("AR"));
        assertTrue(valuesOf(countQuery, "type").contains(VISIBLE_TYPES_FILTER));

        //Then
        assertNotNull(response);
        assertNotNull(response.getDelegations());
        assertNotNull(response.getPageInfo());
        assertFalse(response.getDelegations().isEmpty());
        Delegation actualDelegation = response.getDelegations().get(0);
        PageInfo actualPageInfo = response.getPageInfo();

        assertEquals(actualDelegation.getId(), delegationEntity.getId());
        assertEquals(actualDelegation.getType(), delegationEntity.getType());
        assertEquals(actualDelegation.getProductId(), delegationEntity.getProductId());
        assertEquals(actualDelegation.getTo(), delegationEntity.getTo());
        assertEquals(actualDelegation.getFrom(), delegationEntity.getFrom());
        assertEquals(actualDelegation.getInstitutionFromName(), delegationEntity.getInstitutionFromName());
        assertEquals(actualDelegation.getInstitutionFromRootName(), delegationEntity.getInstitutionFromRootName());
        assertEquals(actualPageInfo, expectedPageInfo);
    }
    private GetDelegationParameters createDelegationParameters(String from, String to, String productId,
                                                               String search, String taxCode, Order order,
                                                               Integer page, Integer size) {
        return GetDelegationParameters.builder()
                .from(from)
                .to(to)
                .productId(productId)
                .search(search)
                .taxCode(taxCode)
                .order(order)
                .page(page)
                .size(size)
                .build();
    }

    @Test
    void updateDelegation() {

        String description = "description";
        String rootName = "rootName";
        String institutionId = "institutionId";

        Institution institutionUpdate = new Institution();
        institutionUpdate.setId(institutionId);
        institutionUpdate.setDescription(description);
        institutionUpdate.setParentDescription(rootName);

        //when
        final Executable executable = () -> delegationConnectorImpl.updateDelegation(institutionUpdate);

        Assertions.assertDoesNotThrow(executable);
        verify(delegationRepository, times(2)).updateMulti(any(), any(), any());
        verify(delegationRepository, times(2)).updateMulti(
                queryCaptor.capture(), any(), Mockito.eq(DelegationEntity.class));
        assertEquals("institutionId",
                queryCaptor.getAllValues().get(0).getQueryObject().getString("to"));
        assertEquals("institutionId",
                queryCaptor.getAllValues().get(1).getQueryObject().getString("from"));

    }

    @Test
    void updateDelegation_shouldAlwaysUpdateDelegateReferences() {

        String description = "description";
        String institutionId = "institutionId";

        Institution institutionUpdate = new Institution();
        institutionUpdate.setId(institutionId);
        institutionUpdate.setDescription(description);

        //when
        final Executable executable = () -> delegationConnectorImpl.updateDelegation(institutionUpdate);

        Assertions.assertDoesNotThrow(executable);
        verify(delegationRepository, times(2)).updateMulti(any(), any(), any());

    }

    @Test
    void findDelegatorsAndDelegatesTest() {
        final DelegationInstitutionEntity entity1 = new DelegationInstitutionEntity();
        entity1.setId("456");
        entity1.setCreatedAt(OffsetDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        entity1.setProductId("productId");
        entity1.setType(DelegationType.EA);
        final InstitutionEntity instEntity1 = new InstitutionEntity();
        instEntity1.setId("456");
        instEntity1.setDigitalAddress("test1@test.com");
        instEntity1.setDescription("Institution1");
        entity1.setInstitution(instEntity1);

        final DelegationInstitutionEntity entity2 = new DelegationInstitutionEntity();
        entity2.setId("789");
        entity2.setCreatedAt(OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        entity2.setProductId("productId");
        entity2.setType(DelegationType.EA);
        final InstitutionEntity instEntity2 = new InstitutionEntity();
        instEntity2.setId("789");
        instEntity2.setDigitalAddress("test2@test.com");
        instEntity2.setDescription("Institution2");
        entity2.setInstitution(instEntity2);

        final AggregationResults<DelegationInstitutionEntity> aggregationResults = new AggregationResults<>(List.of(entity1, entity2), new Document());
        when(mongoTemplate.aggregate(any(Aggregation.class), anyString(), any(Class.class))).thenReturn(aggregationResults);

        final List<DelegationInstitution> delegators = delegationConnectorImpl.findDelegators("institutionId", "productId", DelegationType.EA, 123L, 100);
        final List<DelegationInstitution> delegates = delegationConnectorImpl.findDelegates("institutionId", "productId", DelegationType.EA, 123L, 100);
        ArgumentCaptor<Aggregation> aggregationCaptor = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongoTemplate, times(2)).aggregate(
                aggregationCaptor.capture(), anyString(), any(Class.class));
        assertJoinPipelineScopesBothSides(aggregationCaptor.getAllValues().get(0), "from", "AR");
        assertJoinPipelineScopesBothSides(aggregationCaptor.getAllValues().get(1), "to", "AR");
        aggregationCaptor.getAllValues().forEach(aggregation -> {
            List<Object> typeFilters = valuesOf(aggregation.toPipeline(Aggregation.DEFAULT_CONTEXT).get(0), "type");
            assertTrue(typeFilters.contains(VISIBLE_TYPES_FILTER));
            assertTrue(typeFilters.contains(DelegationType.EA));
        });

        assertEquals(2, delegators.size());
        assertEquals(2, delegates.size());

        assertEquals(1704067200000L, delegators.get(0).getId());
        assertEquals(1704067200000L, delegates.get(0).getId());
        assertEquals("456", delegators.get(0).getDelegationId());
        assertEquals("456", delegates.get(0).getDelegationId());
        assertEquals("456", delegators.get(0).getInstitution().getId());
        assertEquals("456", delegates.get(0).getInstitution().getId());
        assertEquals("productId", delegators.get(0).getDelegationProductId());
        assertEquals("productId", delegates.get(0).getDelegationProductId());
        assertEquals(DelegationType.EA, delegators.get(0).getDelegationType());
        assertEquals(DelegationType.EA, delegates.get(0).getDelegationType());
        assertEquals("test1@test.com", delegators.get(0).getInstitution().getDigitalAddress());
        assertEquals("test1@test.com", delegates.get(0).getInstitution().getDigitalAddress());
        assertEquals("Institution1", delegators.get(0).getInstitution().getDescription());
        assertEquals("Institution1", delegates.get(0).getInstitution().getDescription());

        assertEquals(1735689600000L, delegators.get(1).getId());
        assertEquals(1735689600000L, delegates.get(1).getId());
        assertEquals("789", delegators.get(1).getDelegationId());
        assertEquals("789", delegates.get(1).getDelegationId());
        assertEquals("789", delegators.get(1).getInstitution().getId());
        assertEquals("789", delegates.get(1).getInstitution().getId());
        assertEquals("productId", delegators.get(1).getDelegationProductId());
        assertEquals("productId", delegates.get(1).getDelegationProductId());
        assertEquals(DelegationType.EA, delegators.get(1).getDelegationType());
        assertEquals(DelegationType.EA, delegates.get(1).getDelegationType());
        assertEquals("test2@test.com", delegators.get(1).getInstitution().getDigitalAddress());
        assertEquals("test2@test.com", delegates.get(1).getInstitution().getDigitalAddress());
        assertEquals("Institution2", delegators.get(1).getInstitution().getDescription());
        assertEquals("Institution2", delegates.get(1).getInstitution().getDescription());
    }

    @Test
    void delegationLookupsPreserveCompatibilityOwnershipRules() {
        when(ownershipPolicy.and(any(Criteria.class))).thenAnswer(invocation ->
                new Criteria().andOperator(
                        invocation.getArgument(0),
                        Criteria.where("tenantId").in("AR", null)));
        when(ownershipPolicy.criteria("institution.tenantId"))
                .thenReturn(Criteria.where("institution.tenantId").in("AR", null));
        when(mongoTemplate.aggregate(any(Aggregation.class), anyString(),
                eq(DelegationInstitutionEntity.class)))
                .thenReturn(new AggregationResults<>(List.of(), new Document()));

        delegationConnectorImpl.findDelegators(
                "institutionId", "productId", DelegationType.EA, null, 100);
        delegationConnectorImpl.findDelegates(
                "institutionId", "productId", DelegationType.EA, null, 100);

        ArgumentCaptor<Aggregation> aggregationCaptor = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongoTemplate, times(2)).aggregate(
                aggregationCaptor.capture(), anyString(), eq(DelegationInstitutionEntity.class));
        Document ownershipCondition = new Document("$in", java.util.Arrays.asList("AR", null));
        assertJoinPipelineScopesBothSides(
                aggregationCaptor.getAllValues().get(0), "from", ownershipCondition);
        assertJoinPipelineScopesBothSides(
                aggregationCaptor.getAllValues().get(1), "to", ownershipCondition);
    }

    @Test
    void findFromDateTest() {
        final DelegationPageEntity delegationPageEntity = new DelegationPageEntity();
        delegationPageEntity.setDelegations(List.of(
                new DelegationEntity(),
                new DelegationEntity(),
                new DelegationEntity()
        ));
        final DelegationPageEntity.PageInfo pageInfo = new DelegationPageEntity.PageInfo();
        pageInfo.setTotalElements(3L);
        delegationPageEntity.setPageInfo(List.of(pageInfo));

        when(mongoTemplate.aggregate(any(Aggregation.class), eq("Delegations"), eq(DelegationPageEntity.class)))
                .thenReturn(new AggregationResults<>(List.of(delegationPageEntity), new Document()));

        final DelegationWithPagination result0 = delegationConnectorImpl.findFromDate(OffsetDateTime.now(), 0L, 10L);
        assertEquals(3, result0.getDelegations().size());
        assertEquals(0, result0.getPageInfo().getPageNo());
        assertEquals(1, result0.getPageInfo().getTotalPages());
        assertEquals(3, result0.getPageInfo().getTotalElements());
        assertEquals(10, result0.getPageInfo().getPageSize());

        final DelegationWithPagination result1 = delegationConnectorImpl.findFromDate(OffsetDateTime.now(), null, null);
        assertEquals(3, result1.getDelegations().size());
        assertEquals(0, result1.getPageInfo().getPageNo());
        assertEquals(1, result1.getPageInfo().getTotalPages());
        assertEquals(3, result1.getPageInfo().getTotalElements());
        assertEquals(100, result1.getPageInfo().getPageSize());

        final DelegationWithPagination result2 = delegationConnectorImpl.findFromDate(OffsetDateTime.now(), -1L, -1L);
        assertEquals(3, result2.getDelegations().size());
        assertEquals(0, result2.getPageInfo().getPageNo());
        assertEquals(1, result2.getPageInfo().getTotalPages());
        assertEquals(3, result2.getPageInfo().getTotalElements());
        assertEquals(100, result2.getPageInfo().getPageSize());

        ArgumentCaptor<Aggregation> aggregationCaptor = ArgumentCaptor.forClass(Aggregation.class);
        verify(mongoTemplate, times(3)).aggregate(
                aggregationCaptor.capture(), eq("Delegations"), eq(DelegationPageEntity.class));
        aggregationCaptor.getAllValues().forEach(this::assertFirstStageScopesTenant);
    }

  @Test
  void countDelegations_shouldReturnCountsByProduct() {
    ArgumentCaptor<Aggregation> aggregationCaptor = ArgumentCaptor.forClass(Aggregation.class);
    OffsetDateTime from = OffsetDateTime.now().minusDays(1);
    OffsetDateTime to = OffsetDateTime.now();

    List<DelegationCount> expected = List.of(
      new DelegationCount("prod-pagopa", 10L),
      new DelegationCount("prod-io", 5L)
    );

    AggregationResults<DelegationCount> aggregationResults =
      new AggregationResults<>(expected, new Document());

    when(mongoTemplate.aggregate(
      any(Aggregation.class),
      eq("Delegations"),
      eq(DelegationCount.class)))
      .thenReturn(aggregationResults);

    List<DelegationCount> result =
      delegationConnectorImpl.countDelegations(from, to, "prod-pagopa");

    verify(mongoTemplate).aggregate(
      aggregationCaptor.capture(),
      eq("Delegations"),
      eq(DelegationCount.class));
    assertFirstStageScopesTenant(aggregationCaptor.getValue());
    assertTrue(valuesOf(aggregationCaptor.getValue().toPipeline(Aggregation.DEFAULT_CONTEXT).get(0), "type")
            .isEmpty());

    assertEquals(2, result.size());

    assertEquals("prod-pagopa", result.get(0).getProductId());
    assertEquals(10L, result.get(0).getCount());

    assertEquals("prod-io", result.get(1).getProductId());
    assertEquals(5L, result.get(1).getCount());
  }

  @Test
  void countDelegations_shouldReturnCountsForAllProductsWhenProductIdIsNull() {
    ArgumentCaptor<Aggregation> aggregationCaptor = ArgumentCaptor.forClass(Aggregation.class);
    when(ownershipPolicy.and(any(Criteria.class))).thenAnswer(invocation ->
            new Criteria().andOperator(
                    invocation.getArgument(0),
                    Criteria.where("tenantId").in("AR", null)));
    OffsetDateTime from = OffsetDateTime.now().minusDays(1);
    OffsetDateTime to = OffsetDateTime.now();

    List<DelegationCount> expected = List.of(
      new DelegationCount("prod-pagopa", 10L),
      new DelegationCount("prod-io", 5L),
      new DelegationCount("prod-pn", 2L)
    );

    when(mongoTemplate.aggregate(
      any(Aggregation.class),
      eq("Delegations"),
      eq(DelegationCount.class)))
      .thenReturn(new AggregationResults<>(expected, new Document()));

    List<DelegationCount> result =
      delegationConnectorImpl.countDelegations(from, to, null);

    verify(mongoTemplate).aggregate(
      aggregationCaptor.capture(),
      eq("Delegations"),
      eq(DelegationCount.class));
    assertFirstStageScopesTenant(aggregationCaptor.getValue());
    assertTrue(aggregationCaptor.getValue()
            .toPipeline(Aggregation.DEFAULT_CONTEXT).get(0).toString().contains("$in"));

    assertEquals(expected, result);
  }

  private void assertFirstStageScopesTenant(Aggregation aggregation) {
    Document firstStage = aggregation.toPipeline(Aggregation.DEFAULT_CONTEXT).get(0);
    assertTrue(firstStage.containsKey("$match"));
  assertTrue(firstStage.get("$match", Document.class).toString().contains("tenantId"));
  }

  private static List<Object> valuesOf(Object node, String key) {
    List<Object> values = new ArrayList<>();
    if (node instanceof Map<?, ?> map) {
      map.forEach((k, v) -> {
        if (key.equals(k)) {
          values.add(v);
        }
        values.addAll(valuesOf(v, key));
      });
    } else if (node instanceof Collection<?> collection) {
      collection.forEach(v -> values.addAll(valuesOf(v, key)));
    }
    return values;
  }

  private void assertJoinPipelineScopesBothSides(
          Aggregation aggregation, String localField, Object ownershipCondition) {
    List<Document> stages = aggregation.toPipeline(Aggregation.DEFAULT_CONTEXT);
    assertEquals(6, stages.size());
    assertEquals(new Document("tenantId", ownershipCondition),
            stages.get(0).get("$match", Document.class).getList("$and", Document.class).get(1));
    assertEquals(new Document("$sort", new Document("createdAt", 1)), stages.get(1));
    assertEquals(new Document("from", "Institution")
                    .append("localField", localField)
                    .append("foreignField", "_id")
                    .append("as", "institution"),
            stages.get(2).get("$lookup", Document.class));
    assertEquals(new Document("$unwind", "$institution"), stages.get(3));
    assertEquals(new Document("$match", new Document("institution.tenantId", ownershipCondition)),
            stages.get(4));
    assertEquals(100, stages.get(5).get("$limit", Number.class).intValue());
  }

}
