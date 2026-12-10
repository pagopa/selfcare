package it.pagopa.selfcare.mscore.web.model.delegation;

/**
 * Delegation types exposed by the REST API. It intentionally does not include MEMBERSHIP and RECIPIENT
 * of the model enum, so that the OpenAPI contract keeps the types already known by the consumers.
 */
public enum DelegationTypeResource {
    PT,
    AOO,
    EA
}
