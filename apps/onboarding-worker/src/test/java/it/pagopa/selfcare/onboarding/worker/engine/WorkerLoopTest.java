package it.pagopa.selfcare.onboarding.worker.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.config.TenantRegistryStartupValidator;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.recovery.RecoveryScan;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.tenant.TenantRegistry;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;

@QuarkusTest
class WorkerLoopTest extends WorkerTest {

  private static final Duration MAX_WAIT = Duration.ofSeconds(30);

  @Inject RecoveryScan recovery;
  @Inject TenantRegistry tenants;
  @Inject WorkflowEvents events;
  @Inject WorkerConfig config;
  @Inject BeanManager beanManager;

  @Test
  void start_competingWorkersApplyEachCommandOnce() throws InterruptedException {
    int commands = 40;
    for (int number = 0; number < commands; number++) {
      accept(
          onboarding("onboarding-" + number, WorkflowType.USERS_PG, OnboardingStatus.PENDING),
          CommandEvent.PROCESSING_REQUESTED);
    }
    List<WorkerLoop> workers =
        List.of(worker(executions, runner, 4), worker(executions, runner, 4));

    workers.forEach(worker -> worker.start(new StartupEvent()));
    try {
      waitForCompleted(commands);
    } finally {
      for (WorkerLoop worker : workers) {
        worker.stop(new ShutdownEvent());
      }
    }

    verify(completionService, times(commands)).persistUsers(any());
    verify(completionService, times(commands)).persistActivatedAt(any());
    assertEquals(
        commands,
        collections
            .onboardings()
            .countDocuments(
                Filters.and(Filters.eq("status", "COMPLETED"), Filters.eq("revision", 1L))));
    assertEquals(
        commands,
        collections
            .executions()
            .countDocuments(
                Filters.and(
                    Filters.eq("status", "SUCCEEDED"), Filters.eq("leaseGeneration", 1L))));
  }

  @Test
  void start_aLongQueueDoesNotStopTheOtherTenants() throws InterruptedException {
    Execution endless = new Execution(new Document("tenantId", "AR"));
    Execution waiting = new Execution(new Document("tenantId", "PNPG"));
    ExecutionStore queue = mock(ExecutionStore.class);
    when(queue.claim(anyString(), any(), any()))
        .thenAnswer(
            invocation ->
                Optional.of(
                    "AR".equals(TenantContext.requiredTenant()) ? endless : waiting));
    ExecutionRunner slowRunner = mock(ExecutionRunner.class);
    doAnswer(
            invocation -> {
              Thread.sleep(100);
              return null;
            })
        .when(slowRunner)
        .run(any(), any());
    WorkerLoop worker = worker(queue, slowRunner, 1);

    worker.start(new StartupEvent());
    try {
      verify(slowRunner, timeout(5000).atLeast(3)).run(eq(endless), any());
      verify(slowRunner, timeout(5000).atLeast(3)).run(eq(waiting), any());
    } finally {
      worker.stop(new ShutdownEvent());
    }
  }

  @Test
  void start_waitsForTheValidationOfTheTenants() {
    assertTrue(
        startupPriority(WorkerLoop.class)
            > startupPriority(TenantRegistryStartupValidator.class));
  }

  @Test
  void start_aPausedWorkerTakesNothing() throws InterruptedException {
    ExecutionStore queue = mock(ExecutionStore.class);
    WorkerConfig paused = running(1);
    when(paused.paused()).thenReturn(true);
    WorkerLoop worker = new WorkerLoop(queue, runner, recovery, tenants, events, paused);

    worker.start(new StartupEvent());
    try {
      verify(queue, after(300).never()).claim(anyString(), any(), any());
      assertTrue(worker.lastPoll().isEmpty());
    } finally {
      worker.stop(new ShutdownEvent());
    }
  }

  @Test
  void start_continuesWhenTheDatabaseOfATenantDoesNotAnswer() throws InterruptedException {
    accept(
        onboarding(ID, WorkflowType.USERS_PG, OnboardingStatus.PENDING),
        CommandEvent.PROCESSING_REQUESTED);
    ExecutionStore queue = mock(ExecutionStore.class);
    when(queue.claim(anyString(), any(), any()))
        .thenAnswer(
            invocation -> {
              if ("AR".equals(TenantContext.requiredTenant())) {
                throw new IllegalStateException("not available");
              }
              return executions.claim(
                  invocation.getArgument(0),
                  invocation.getArgument(1),
                  invocation.getArgument(2));
            });
    WorkerLoop worker = worker(queue, runner, 1);

    worker.start(new StartupEvent());
    try {
      waitForCompleted(1);
    } finally {
      worker.stop(new ShutdownEvent());
    }

    verify(completionService, times(1)).persistUsers(any());
  }

  @Test
  void stop_waitsForTheRunningStepAndGivesTheRestBack() throws InterruptedException {
    accept(
        onboarding(ID, WorkflowType.USERS_PG, OnboardingStatus.PENDING),
        CommandEvent.PROCESSING_REQUESTED);
    doAnswer(
            invocation -> {
              Thread.sleep(500);
              return null;
            })
        .when(completionService)
        .persistUsers(any());
    WorkerLoop worker = worker(executions, runner, 1);
    worker.start(new StartupEvent());
    verify(completionService, timeout(5000)).persistUsers(any());

    worker.stop(new ShutdownEvent());

    verify(completionService, never()).persistActivatedAt(any());
    Document execution = collections.executions().find().first();
    assertEquals("READY", execution.getString("status"));
    assertEquals(
        "SUCCEEDED",
        execution
            .get("steps", Document.class)
            .get("CREATE_USERS", Document.class)
            .getString("status"));
  }

  private int startupPriority(Class<?> bean) {
    return beanManager.resolveObserverMethods(new StartupEvent()).stream()
        .filter(observer -> observer.getBeanClass() == bean)
        .findFirst()
        .orElseThrow()
        .getPriority();
  }

  private WorkerLoop worker(ExecutionStore queue, ExecutionRunner runner, int concurrency) {
    return new WorkerLoop(queue, runner, recovery, tenants, events, running(concurrency));
  }

  /** The configuration of the tests, with the polling started. */
  private WorkerConfig running(int concurrency) {
    WorkerConfig running = mock(WorkerConfig.class, AdditionalAnswers.delegatesTo(config));
    when(running.paused()).thenReturn(false);
    when(running.concurrency()).thenReturn(concurrency);
    when(running.pollInterval()).thenReturn(Duration.ofMillis(20));
    return running;
  }

  private void waitForCompleted(int expected) throws InterruptedException {
    Instant deadline = Instant.now().plus(MAX_WAIT);
    while (collections.onboardings().countDocuments(Filters.eq("status", "COMPLETED"))
        < expected) {
      assertTrue(Instant.now().isBefore(deadline), "Not completed in time");
      Thread.sleep(50);
    }
  }
}
