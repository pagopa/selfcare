package it.pagopa.selfcare.contractscrm.client.auth;

import io.smallrye.mutiny.Uni;
import it.pagopa.selfcare.contractscrm.config.ContractsCrmConfig;
import it.pagopa.selfcare.m2m.MachineTokenClient;
import jakarta.enterprise.context.ApplicationScoped;

/** Obtains the tenant's session token from auth using the shared M2M cache. */
@ApplicationScoped
public class MachineTokenProvider {

  private final ContractsCrmConfig config;
  private final MachineTokenClient tokenClient;

  public MachineTokenProvider(ContractsCrmConfig config, MachineTokenClient tokenClient) {
    this.config = config;
    this.tokenClient = tokenClient;
  }

  public Uni<String> getToken() {
    return Uni.createFrom().completionStage(() -> tokenClient.token(config.tenantId()));
  }
}
