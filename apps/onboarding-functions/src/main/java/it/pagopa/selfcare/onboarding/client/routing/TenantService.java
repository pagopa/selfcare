package it.pagopa.selfcare.onboarding.client.routing;

/**
 * Downstream services deployed per tenant. {@code staticUrlProperty} is the URL of one client of
 * the service: every client of the same service must share it, and requests are rewritten from it
 * onto the tenant URL.
 */
public enum TenantService {
  INSTITUTION_MS("institution-ms", "org.openapi.quarkus.core_json.api.InstitutionApi"),
  USER_MS("user-ms", "org.openapi.quarkus.user_json.api.UserApi"),
  DOCUMENT_MS("document-ms", "org.openapi.quarkus.document_json.api.DocumentControllerApi"),
  PRODUCT_MS("product-ms", "org.openapi.quarkus.product_json.api.ProductApi"),
  PARTY_REGISTRY_PROXY(
      "party-registry-proxy", "org.openapi.quarkus.party_registry_proxy_json.api.InstitutionApi");

  private final String key;
  private final String clientClass;

  TenantService(String key, String clientClass) {
    this.key = key;
    this.clientClass = clientClass;
  }

  public String key() {
    return key;
  }

  String staticUrlProperty() {
    return "quarkus.rest-client.\"" + clientClass + "\".url";
  }
}
