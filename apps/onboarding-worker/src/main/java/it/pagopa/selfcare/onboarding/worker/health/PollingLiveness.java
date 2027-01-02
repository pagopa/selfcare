package it.pagopa.selfcare.onboarding.worker.health;

import it.pagopa.selfcare.onboarding.worker.engine.WorkerLoop;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Liveness;

/**
 * Restarts a worker that no longer looks at the queue. An unavailable database is not a reason: a
 * restart would not help, and the backlog alert covers it.
 */
@Liveness
@ApplicationScoped
@RequiredArgsConstructor
public class PollingLiveness implements HealthCheck {

  /** Longer than a pass in which the database of every tenant does not answer. */
  static final Duration MAX_SILENCE = Duration.ofMinutes(5);

  private final WorkerLoop workerLoop;

  @Override
  public HealthCheckResponse call() {
    boolean polling =
        workerLoop
            .lastPoll()
            .map(lastPoll -> lastPoll.plus(MAX_SILENCE).isAfter(Instant.now()))
            .orElse(true);
    return HealthCheckResponse.named("workflow-polling").status(polling).build();
  }
}
