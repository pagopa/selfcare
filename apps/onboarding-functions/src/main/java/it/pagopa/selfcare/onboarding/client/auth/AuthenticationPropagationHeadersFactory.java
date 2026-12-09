package it.pagopa.selfcare.onboarding.client.auth;

import it.pagopa.selfcare.m2m.MachineTokenClient;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.MultivaluedMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.microprofile.rest.client.ext.ClientHeadersFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds to every outbound call the tenant of the current execution and a service token issued by
 * Auth for that tenant (via the M2M proxy). The token is acquired here, inside the activity or
 * HTTP trigger performing the call, and never stored in Durable inputs, outputs or history. A
 * failure is rethrown so the activity fails and the Durable retry policy applies.
 */
@ApplicationScoped
public class AuthenticationPropagationHeadersFactory implements ClientHeadersFactory {

  private static final Logger LOGGER =
      LoggerFactory.getLogger(AuthenticationPropagationHeadersFactory.class);
  private static final long TOKEN_TIMEOUT_SECONDS = 15;

  private final MachineTokenClient machineTokenClient;

  @Inject
  public AuthenticationPropagationHeadersFactory(MachineTokenClient machineTokenClient) {
    this.machineTokenClient = machineTokenClient;
  }

  @Override
  public MultivaluedMap<String, String> update(
      MultivaluedMap<String, String> incomingHeaders,
      MultivaluedMap<String, String> clientOutgoingHeaders) {
    String tenant = incomingHeaders.getFirst(TenantContext.TENANT_HEADER);
    if (tenant == null || tenant.isBlank()) {
      tenant = TenantContext.currentTenant();
    }
    String resolvedTenant = TenantContext.resolve(tenant);
    clientOutgoingHeaders.put("Authorization", List.of("Bearer " + serviceToken(resolvedTenant)));
    clientOutgoingHeaders.put(TenantContext.TENANT_HEADER, List.of(resolvedTenant));
    LOGGER.info("Propagating tenant={}", resolvedTenant);
    return clientOutgoingHeaders;
  }

  private String serviceToken(String tenant) {
    try {
      return machineTokenClient
          .token(tenant)
          .toCompletableFuture()
          .get(TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while acquiring service token", e);
    } catch (ExecutionException | TimeoutException e) {
      throw new IllegalStateException(
          "Unable to acquire service token for tenant " + tenant, e.getCause() != null ? e.getCause() : e);
    }
  }
}