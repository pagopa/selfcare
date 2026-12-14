package it.pagopa.selfcare.mscore.connector.dao;

import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.mscore.connector.dao.model.InstitutionCounterEntity;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InstitutionIdSeqGeneratorTest {

    @Mock
    MongoOperations mongoOperations;

    @Captor
    ArgumentCaptor<Query> queryCaptor;

    @Captor
    ArgumentCaptor<Update> updateCaptor;

    @Captor
    ArgumentCaptor<FindAndModifyOptions> optionsCaptor;

    private final TenantContext tenantContext = new TenantContext();

    private InstitutionIdSeqGenerator generator;

    @BeforeEach
    void setUp() {
        tenantContext.setTenantId("AR");
        generator = generator("AR");
    }

    @AfterEach
    void tearDown() {
        tenantContext.clear();
    }

    private InstitutionIdSeqGenerator generator(String enabledTenants) {
        return new InstitutionIdSeqGenerator(
                mongoOperations, new TenantOwnershipPolicy(tenantContext, true), tenantContext, enabledTenants);
    }

    @Test
    void isEnabledOnlyForTheTenantsInTheList() {
        assertTrue(generator(" ar , PNPG ").isEnabled());
        assertFalse(generator("PNPG").isEnabled());
        assertFalse(generator("").isEnabled());
        tenantContext.setTenantId("PNPG");
        assertFalse(generator("AR").isEnabled());
    }

    @Test
    void nextIncrementsTheTenantCounterWithoutCreatingIt() {
        InstitutionCounterEntity counter = new InstitutionCounterEntity();
        counter.setValue(42L);
        when(mongoOperations.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(InstitutionCounterEntity.class))).thenReturn(counter);

        assertEquals(Optional.of(42), generator.next("institution-1"));

        verify(mongoOperations).findAndModify(queryCaptor.capture(), updateCaptor.capture(),
                optionsCaptor.capture(), eq(InstitutionCounterEntity.class));
        Document queryObject = queryCaptor.getValue().getQueryObject();
        assertEquals("idSeq", queryObject.getString("id"));
        assertEquals("AR", queryObject.getString("tenantId"));
        assertEquals(new Document("value", 1), updateCaptor.getValue().getUpdateObject().get("$inc"));
        assertFalse(optionsCaptor.getValue().isUpsert());
        assertTrue(optionsCaptor.getValue().isReturnNew());
    }

    @Test
    void nextReturnsEmptyWhenTheCounterIsMissing() {
        when(mongoOperations.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(InstitutionCounterEntity.class))).thenReturn(null);

        assertEquals(Optional.empty(), generator.next("institution-1"));
    }
}
