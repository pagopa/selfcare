package it.pagopa.selfcare.onboarding.worker.engine;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.recovery.RecoveryScan;
import it.pagopa.selfcare.tenant.TenantRegistry;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;

/** Takes due executions from the queue of every tenant and runs a limited number of them. */
@Slf4j
@ApplicationScoped
public class WorkerLoop {

  private final ExecutionStore executions;
  private final ExecutionRunner runner;
  private final RecoveryScan recovery;
  private final List<String> tenantIds;
  private final WorkflowEvents events;
  private final WorkerConfig config;

  private final String owner;
  private final Semaphore freeSlots;
  private final ExecutorService runs;
  private final Thread poller = new Thread(this::poll, "workflow-poller");
  private final ScheduledExecutorService maintenance =
      Executors.newSingleThreadScheduledExecutor(
          task -> {
            Thread thread = new Thread(task, "workflow-maintenance");
            thread.setDaemon(true);
            return thread;
          });

  /** Used by the poller only. */
  private int nextTenant;

  private volatile boolean stopping;
  private volatile Instant lastPoll = Instant.now();

  public WorkerLoop(
      ExecutionStore executions,
      ExecutionRunner runner,
      RecoveryScan recovery,
      TenantRegistry tenants,
      WorkflowEvents events,
      WorkerConfig config) {
    this.executions = executions;
    this.runner = runner;
    this.recovery = recovery;
    this.tenantIds = tenants.supportedTenantIds().stream().sorted().toList();
    this.events = events;
    this.config = config;
    this.owner = config.revision() + ":" + UUID.randomUUID();
    this.freeSlots = new Semaphore(config.concurrency());
    AtomicInteger number = new AtomicInteger();
    this.runs =
        Executors.newFixedThreadPool(
            config.concurrency(),
            task -> {
              Thread thread = new Thread(task, "workflow-run-" + number.incrementAndGet());
              thread.setDaemon(true);
              return thread;
            });
    this.poller.setDaemon(true);
  }

  /** Last at startup: with a configuration that is not valid the application stops before this. */
  void start(@Observes @Priority(Interceptor.Priority.PLATFORM_AFTER) StartupEvent event) {
    log.info(
        "event=worker_started owner={} paused={} concurrency={}",
        owner,
        config.paused(),
        config.concurrency());
    schedule(this::reportBacklog, config.backlogReportInterval());
    if (!config.paused()) {
      schedule(this::recover, config.recovery().interval());
      poller.start();
    }
  }

  /**
   * Running steps have some time to finish. The lease of the others is not given back, because what
   * they asked to other services can still happen: another worker continues when it expires.
   */
  void stop(@Observes ShutdownEvent event) throws InterruptedException {
    stopping = true;
    poller.interrupt();
    maintenance.shutdownNow();
    runs.shutdown();
    if (!runs.awaitTermination(config.shutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
      log.warn("event=worker_stopped_with_running_steps owner={}", owner);
      runs.shutdownNow();
    }
  }

  /** Time of the last look at the queue. Empty when the worker is paused. */
  public Optional<Instant> lastPoll() {
    return config.paused() ? Optional.empty() : Optional.of(lastPoll);
  }

  private void schedule(Runnable task, Duration interval) {
    maintenance.scheduleWithFixedDelay(
        task, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
  }

  private void poll() {
    while (!stopping) {
      try {
        lastPoll = Instant.now();
        if (!claimFromEveryTenant()) {
          Thread.sleep(config.pollInterval().toMillis());
        }
      } catch (InterruptedException exception) {
        // Only the shutdown interrupts this thread.
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  /**
   * Each free slot goes to the next tenant in turn, so that a long queue does not stop the others.
   *
   * @return false when the queues are empty and the next look can wait
   */
  private boolean claimFromEveryTenant() throws InterruptedException {
    boolean claimed = false;
    for (int looked = 0; looked < tenantIds.size(); looked++) {
      if (!freeSlots.tryAcquire(config.pollInterval().toMillis(), TimeUnit.MILLISECONDS)) {
        return true;
      }
      String tenantId = tenantIds.get(nextTenant);
      nextTenant = (nextTenant + 1) % tenantIds.size();
      Optional<Execution> execution = claim(tenantId);
      if (execution.isPresent()) {
        claimed = true;
        runs.execute(() -> run(execution.get()));
      } else {
        freeSlots.release();
      }
    }
    return claimed;
  }

  private Optional<Execution> claim(String tenantId) {
    try (TenantContext.Scope ignored = TenantContext.open(tenantId)) {
      return executions.claim(owner, Instant.now(), config.leaseDuration());
    } catch (RuntimeException exception) {
      events.passFailed("claim", tenantId, exception);
      return Optional.empty();
    }
  }

  private void run(Execution execution) {
    try {
      runner.run(execution, () -> stopping);
    } catch (RuntimeException exception) {
      // Nothing could be written: the lease expires and the execution is taken again.
      events.passFailed("run", execution.tenantId(), exception);
    } finally {
      freeSlots.release();
    }
  }

  private void recover() {
    forEveryTenant("recovery", recovery::run);
  }

  private void reportBacklog() {
    forEveryTenant(
        "backlog",
        () -> {
          Instant now = Instant.now();
          long oldestDueSeconds =
              executions
                  .oldestDue(now)
                  .map(due -> Duration.between(due, now).toSeconds())
                  .orElse(0L);
          events.backlog(
              TenantContext.requiredTenant(), executions.openByStatus(), oldestDueSeconds);
        });
  }

  private void forEveryTenant(String phase, Runnable task) {
    for (String tenantId : tenantIds) {
      try (TenantContext.Scope ignored = TenantContext.open(tenantId)) {
        task.run();
      } catch (RuntimeException exception) {
        events.passFailed(phase, tenantId, exception);
      }
    }
  }
}
