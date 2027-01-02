package it.pagopa.selfcare.onboarding.worker.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.LeaseLostException;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@QuarkusTest
class AttemptExecutorTest extends WorkerTest {

  private static final Duration SHORT_LEASE = Duration.ofMillis(600);
  private static final Duration LONG_TIMEOUT = Duration.ofSeconds(30);

  private AttemptExecutor attempts;
  private Execution execution;

  @BeforeEach
  void claimWithAShortLease() {
    WorkerConfig config = mock(WorkerConfig.class);
    when(config.leaseDuration()).thenReturn(SHORT_LEASE);
    attempts = new AttemptExecutor(executions, config);
    accept(
        onboarding(ID, WorkflowType.USERS_PG, OnboardingStatus.PENDING),
        CommandEvent.PROCESSING_REQUESTED);
    execution = executions.claim("worker", Instant.now(), SHORT_LEASE).orElseThrow();
  }

  @AfterEach
  void stopThreads() {
    attempts.stop();
  }

  @Test
  void run_keepsTheLeaseDuringALongAttempt() {
    boolean takenByOthers =
        attempts.run(
            execution,
            LONG_TIMEOUT,
            () -> {
              sleep(SHORT_LEASE.multipliedBy(3));
              return claim().isPresent();
            });

    assertEquals(false, takenByOthers);
  }

  @Test
  void run_interruptsAnAttemptThatIsTooLong() throws InterruptedException {
    CountDownLatch interrupted = new CountDownLatch(1);

    assertThrows(
        StepTimeoutException.class,
        () ->
            attempts.run(execution, Duration.ofMillis(200), () -> waitUntilStopped(interrupted)));

    assertTrue(interrupted.await(5, TimeUnit.SECONDS));
  }

  @Test
  void run_stopsWhenAnotherWorkerHasTheExecution() throws InterruptedException {
    CountDownLatch interrupted = new CountDownLatch(1);

    assertThrows(
        LeaseLostException.class,
        () ->
            attempts.run(
                execution,
                LONG_TIMEOUT,
                () -> {
                  collections
                      .executions()
                      .updateOne(
                          Filters.eq("_id", execution.id()), Updates.inc("leaseGeneration", 1L));
                  return waitUntilStopped(interrupted);
                }));

    assertTrue(interrupted.await(5, TimeUnit.SECONDS));
  }

  @Test
  void run_givesTheTenantToTheAttemptAndTheFailureToTheCaller() {
    IllegalStateException failure = new IllegalStateException();

    assertEquals(
        TENANT, attempts.run(execution, LONG_TIMEOUT, TenantContext::requiredTenant));
    assertSame(
        failure,
        assertThrows(
            IllegalStateException.class,
            () ->
                attempts.run(
                    execution,
                    LONG_TIMEOUT,
                    () -> {
                      throw failure;
                    })));
  }

  private static Void waitUntilStopped(CountDownLatch interrupted) {
    try {
      Thread.sleep(LONG_TIMEOUT.toMillis());
    } catch (InterruptedException exception) {
      interrupted.countDown();
    }
    return null;
  }

  private static void sleep(Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
