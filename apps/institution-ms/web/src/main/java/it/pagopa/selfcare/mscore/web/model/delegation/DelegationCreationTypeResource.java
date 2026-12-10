package it.pagopa.selfcare.mscore.web.model.delegation;

/**
 * Delegation types accepted and returned by the APIs that create a delegation. Unlike {@link DelegationTypeResource},
 * it also includes MEMBERSHIP and RECIPIENT, which are still not returned by the read APIs.
 */
public enum DelegationCreationTypeResource {
    PT,
    AOO,
    EA,
    MEMBERSHIP,
    RECIPIENT
}
