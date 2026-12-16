package it.pagopa.selfcare.mscore.web.model.delegation;

/**
 * Delegation types returned by the read APIs and accepted as their filter. It intentionally does not include
 * MEMBERSHIP and RECIPIENT of the model enum, so that the read contract keeps the types already known by the
 * consumers. The creation APIs use {@link DelegationCreationTypeResource}.
 */
public enum DelegationTypeResource {
    PT,
    AOO,
    EA
}
