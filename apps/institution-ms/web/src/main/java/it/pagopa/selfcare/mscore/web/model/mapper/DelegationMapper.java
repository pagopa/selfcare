package it.pagopa.selfcare.mscore.web.model.mapper;

import it.pagopa.selfcare.mscore.constant.DelegationType;
import it.pagopa.selfcare.mscore.model.delegation.Delegation;
import it.pagopa.selfcare.mscore.model.delegation.DelegationCount;
import it.pagopa.selfcare.mscore.model.delegation.DelegationInstitution;
import it.pagopa.selfcare.mscore.web.model.delegation.*;
import org.mapstruct.Context;
import org.mapstruct.InjectionStrategy;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingConstants;
import org.mapstruct.ValueMapping;

@Mapper(componentModel = "spring", uses = { InstitutionResourceMapper.class }, injectionStrategy = InjectionStrategy.CONSTRUCTOR)
public interface DelegationMapper {

    DelegationType toDelegationType(DelegationTypeResource type);

    // MEMBERSHIP and RECIPIENT are filtered out by the read queries: only the creation APIs return them
    @ValueMapping(source = MappingConstants.ANY_REMAINING, target = MappingConstants.THROW_EXCEPTION)
    DelegationTypeResource toDelegationTypeResource(DelegationType type);

    Delegation toDelegation(DelegationRequest delegation);

    Delegation toDelegation(DelegationRequestFromTaxcode delegation);

    @Mapping(source = "from", target = "institutionId")
    @Mapping(source = "to", target = "brokerId")
    @Mapping(source = "institutionFromName", target = "institutionName")
    @Mapping(source = "institutionToName", target = "brokerName")
    @Mapping(source = "institutionFromRootName", target = "institutionRootName")
    DelegationCreationResponse toDelegationCreationResponse(Delegation delegation);

    @Mapping(source = "from", target = "institutionId")
    @Mapping(source = "to", target = "brokerId")
    @Mapping(source = "toTaxCode", target = "brokerTaxCode")
    @Mapping(source = "fromTaxCode", target = "taxCode")
    @Mapping(source = "institutionFromName", target = "institutionName")
    @Mapping(source = "institutionToName", target = "brokerName")
    @Mapping(source = "institutionFromRootName", target = "institutionRootName")
    DelegationResponse toDelegationResponseGet(Delegation delegation);

    @Mapping(source = "institution", target = "institution", qualifiedByName = "toInstitutionResponseWithType")
    DelegationInstitutionResponse toDelegationInstitutionResponse(DelegationInstitution delegationInstitution, @Context String productId);

    DelegationCountResult toDelegationInstitutionResponse(DelegationCount delegationCount);


}
