package it.pagopa.selfcare.mscore.connector.dao;

import it.pagopa.selfcare.commons.tenant.TenantContext;
import it.pagopa.selfcare.mscore.connector.dao.model.InstitutionCounterEntity;
import it.pagopa.selfcare.mscore.connector.dao.model.InstitutionEntity;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static it.pagopa.selfcare.mscore.connector.dao.model.InstitutionCounterEntity.ID_SEQ_COUNTER_ID;

@Slf4j
@Component
public class InstitutionIdSeqGenerator {

    private final MongoOperations mongoOperations;
    private final TenantOwnershipPolicy ownershipPolicy;
    private final TenantContext tenantContext;
    private final Set<String> enabledTenants;

    public InstitutionIdSeqGenerator(
            MongoOperations mongoOperations,
            TenantOwnershipPolicy ownershipPolicy,
            TenantContext tenantContext,
            @Value("${institution.id-seq.tenants:}") String enabledTenants) {
        this.mongoOperations = mongoOperations;
        this.ownershipPolicy = ownershipPolicy;
        this.tenantContext = tenantContext;
        this.enabledTenants = Arrays.stream(enabledTenants.split(","))
                .map(String::trim)
                .filter(StringUtils::hasText)
                .map(tenantId -> tenantId.toUpperCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        if (this.enabledTenants.isEmpty()) {
            log.info("Automatic idSeq assignment is disabled for every tenant");
        } else {
            log.info("Automatic idSeq assignment is enabled for tenants {}", new TreeSet<>(this.enabledTenants));
        }
    }

    /**
     * Returns whether the tenant of the current request is in the enabled tenants list.
     */
    public boolean isEnabled() {
        return tenantContext.tenantId().map(enabledTenants::contains).orElse(false);
    }

    /**
     * Atomically increments the tenant counter and returns the new value as an idSeq.
     * The counter is never created here: until it is initialized, no idSeq is generated.
     */
    public Optional<String> next() {
        Query query = ownershipPolicy.scope(Query.query(
                Criteria.where(InstitutionCounterEntity.Fields.id.name()).is(ID_SEQ_COUNTER_ID)));
        Update update = new Update().inc(InstitutionCounterEntity.Fields.value.name(), 1);
        InstitutionCounterEntity counter = mongoOperations.findAndModify(
                query,
                update,
                FindAndModifyOptions.options().upsert(false).returnNew(true),
                InstitutionCounterEntity.class);
        return Optional.ofNullable(counter).map(found -> format(found.getValue()));
    }

    /**
     * Formats a counter value as an idSeq with at least two digits (e.g. 9 becomes "09"),
     * the same format as the progressive of the CRM codes.
     */
    static String format(long value) {
        return String.format(Locale.ROOT, "%02d", value);
    }

    /**
     * Assigns the next value of the tenant counter to the institution, or logs a warning if the counter is missing.
     */
    public void assignNext(InstitutionEntity institution) {
        next().ifPresentOrElse(institution::setIdSeq, () -> log.warn(
                "Institution counter {} not found for tenant {}: idSeq not assigned to institution {}",
                ID_SEQ_COUNTER_ID, tenantContext.tenantId().orElse(null), institution.getId()));
    }
}
