package it.pagopa.selfcare.onboarding.worker.config;

import java.time.Duration;

/** Exponential delay between the attempts of the same work. */
public final class Backoff {

  private Backoff() {}

  /**
   * @param failedAttempts at least one
   */
  public static Duration after(int failedAttempts, WorkerConfig.Retry retry) {
    Duration delay = retry.firstInterval();
    for (int i = 1; i < failedAttempts && delay.compareTo(retry.maxInterval()) < 0; i++) {
      delay = delay.multipliedBy(retry.backoffCoefficient());
    }
    return delay.compareTo(retry.maxInterval()) > 0 ? retry.maxInterval() : delay;
  }
}
