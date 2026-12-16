package it.pagopa.selfcare.mscore.api;

import it.pagopa.selfcare.mscore.constant.DelegationState;
import it.pagopa.selfcare.mscore.constant.DelegationType;
import it.pagopa.selfcare.mscore.constant.Order;
import it.pagopa.selfcare.mscore.model.delegation.*;
import it.pagopa.selfcare.mscore.model.institution.Institution;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Set;

public interface DelegationConnector {

    Delegation save(Delegation delegation);

    boolean checkIfExistsWithStatus(Delegation delegation, DelegationState status);

    /**
     * Returns true if the delegator ({@code from}) of the given delegation has an ACTIVE delegation with the same
     * product and type towards an institution other than the given {@code to}.
     */
    boolean checkIfActiveExistsToAnotherInstitution(Delegation delegation);

    List<Delegation> find(String from, String to, String productId, String search, String taxCode, Order order, Integer page, Integer size);

    DelegationWithPagination findFromDate(OffsetDateTime fromDate, Long page, Long size);

    DelegationWithPagination findAndCount(GetDelegationParameters delegationParameters);

    Delegation findByIdAndModifyStatus(String delegationId, DelegationState status);

    boolean checkIfDelegationsAreActive(String institutionId);

    Delegation findAndActivate(Delegation delegation);
    /**
     * Returns the ids, among the given ones, of the institutions that are the delegate ({@code to}) of at least one
     * ACTIVE delegation of a type in {@link DelegationType#VISIBLE_TYPES}.
     */
    Set<String> findInstitutionIdsWithActiveDelegations(Collection<String> institutionIds);

    void updateDelegation(Institution update);

    List<DelegationInstitution> findDelegators(String institutionId, String productId, DelegationType type, Long cursor, int size);

    List<DelegationInstitution> findDelegates(String institutionId, String productId, DelegationType type, Long cursor, int size);

    List<DelegationCount> countDelegations(OffsetDateTime from, OffsetDateTime to, String productId);

}
