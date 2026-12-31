package it.pagopa.selfcare.onboarding.utils;

import com.microsoft.azure.functions.HttpRequestMessage;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.dto.ResendNotificationsFilters;
import java.util.List;
import java.util.Optional;

/** Reads the resend filters from the query parameters of an HTTP trigger. */
public final class ResendNotificationsRequest {

  private ResendNotificationsRequest() {}

  public static ResendNotificationsFilters getResendNotificationsFilters(
      HttpRequestMessage<Optional<String>> request) {
    String from = request.getQueryParameters().get("from");
    String to = request.getQueryParameters().get("to");
    String productId = request.getQueryParameters().get("productId");
    List<String> status =
        request.getQueryParameters().get("status") == null
            ? List.of(OnboardingStatus.COMPLETED.name(), OnboardingStatus.DELETED.name())
            : List.of(request.getQueryParameters().get("status"));
    String institutionId = request.getQueryParameters().get("institutionId");
    String onboardingId = request.getQueryParameters().get("onboardingId");
    String taxCode = request.getQueryParameters().get("taxCode");

    return ResendNotificationsFilters.builder()
        .from(from)
        .to(to)
        .productId(productId)
        .institutionId(institutionId)
        .onboardingId(onboardingId)
        .taxCode(taxCode)
        .status(status)
        .build();
  }
}
