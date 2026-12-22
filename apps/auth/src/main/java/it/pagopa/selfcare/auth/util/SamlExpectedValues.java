package it.pagopa.selfcare.auth.util;

/** Values a SAML response must contain to be addressed to this service by the configured IdP. */
public record SamlExpectedValues(String idpEntityId, String spEntityId, String acsUrl) {}
