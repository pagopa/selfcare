package it.pagopa.selfcare.contractscrm.client.auth;

import io.quarkus.rest.client.reactive.ReactiveClientHeadersFactory;
import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.contractscrm.config.ContractsCrmConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.core.MultivaluedMap;

/** Adds the machine JWT and the tenant header to every onboarding-ms call. */
@ApplicationScoped
public class OnboardingHeadersFactory extends ReactiveClientHeadersFactory {

  static final String AUTHORIZATION_HEADER = "Authorization";
  static final String TENANT_HEADER = "X-Tenant-Id";

  private final MachineTokenProvider machineTokenProvider;
  private final ContractsCrmConfig config;

  public OnboardingHeadersFactory(
      MachineTokenProvider machineTokenProvider, ContractsCrmConfig config) {
    this.machineTokenProvider = machineTokenProvider;
    this.config = config;
  }

  @Override
  public Uni<MultivaluedMap<String, String>> getHeaders(
      MultivaluedMap<String, String> incomingHeaders,
      MultivaluedMap<String, String> clientOutgoingHeaders) {
    return machineTokenProvider.getToken()
        .map(token -> {
          clientOutgoingHeaders.putSingle(AUTHORIZATION_HEADER, "Bearer " + token);
          clientOutgoingHeaders.putSingle(TENANT_HEADER, config.tenantId());
          return clientOutgoingHeaders;
        });
  }
}
