package it.pagopa.selfcare.onboarding.worker.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import it.pagopa.selfcare.onboarding.worker.engine.WorkerLoop;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.eclipse.microprofile.health.HealthCheckResponse.Status;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PollingLivenessTest {

  static Stream<Arguments> lastPolls() {
    return Stream.of(
        Arguments.of(Optional.of(Instant.now()), Status.UP),
        Arguments.of(Optional.of(Instant.now().minus(Duration.ofMinutes(6))), Status.DOWN),
        // Paused
        Arguments.of(Optional.empty(), Status.UP));
  }

  @ParameterizedTest
  @MethodSource("lastPolls")
  void call_isDownOnlyWhenTheWorkerNoLongerLooksAtTheQueue(
      Optional<Instant> lastPoll, Status expected) {
    WorkerLoop workerLoop = mock(WorkerLoop.class);
    when(workerLoop.lastPoll()).thenReturn(lastPoll);

    assertEquals(expected, new PollingLiveness(workerLoop).call().getStatus());
  }
}
