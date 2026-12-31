package it.pagopa.selfcare.onboarding.worker.engine;

import com.mongodb.MongoException;
import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.LeaseLostException;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs one attempt on its own thread, so that the caller can keep the lease alive and give up when
 * the time is over.
 */
@Slf4j
@ApplicationScoped
public class AttemptExecutor {

  private static final int RENEWALS_PER_LEASE = 3;

  private final ExecutionStore executions;
  private final Duration lease;
  private final AtomicInteger threadNumber = new AtomicInteger();
  private final ExecutorService threads =
      Executors.newCachedThreadPool(
          task -> {
            Thread thread = new Thread(task, "workflow-step-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
          });

  public AttemptExecutor(ExecutionStore executions, WorkerConfig config) {
    this.executions = executions;
    this.lease = config.leaseDuration();
  }

  /**
   * @throws StepTimeoutException when the attempt does not end in time. It is interrupted, but what
   *     it already asked to other services can still happen
   * @throws LeaseLostException when the lease could not be kept
   */
  public <T> T run(Execution execution, Duration timeout, Supplier<T> work) {
    executions.renew(execution, Instant.now(), lease);
    Instant leaseEnd = Instant.now().plus(lease);
    Instant deadline = Instant.now().plus(timeout);
    ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
    Future<T> attempt =
        threads.submit(
            () -> {
              Thread.currentThread().setContextClassLoader(classLoader);
              ManagedContext requestContext = Arc.container().requestContext();
              requestContext.activate();
              try (TenantContext.Scope ignored = TenantContext.open(execution.tenantId())) {
                return work.get();
              } finally {
                requestContext.terminate();
              }
            });
    try {
      while (true) {
        Duration wait = min(lease.dividedBy(RENEWALS_PER_LEASE), until(deadline));
        try {
          return attempt.get(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
          if (!Instant.now().isBefore(deadline)) {
            throw new StepTimeoutException("Attempt not completed in " + timeout);
          }
          leaseEnd = renew(execution, leaseEnd);
        }
      }
    } catch (ExecutionException exception) {
      throw unwrap(exception.getCause());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new LeaseLostException(execution.id());
    } finally {
      attempt.cancel(true);
    }
  }

  /** A database that does not answer is tolerated until the lease ends. */
  private Instant renew(Execution execution, Instant leaseEnd) {
    try {
      executions.renew(execution, Instant.now(), lease);
      return Instant.now().plus(lease);
    } catch (MongoException exception) {
      log.warn(
          "event=lease_renewal_failed executionId={} error={}",
          execution.id(),
          FailureKind.describe(exception));
      if (Instant.now().plus(lease.dividedBy(RENEWALS_PER_LEASE)).isAfter(leaseEnd)) {
        throw new LeaseLostException(execution.id());
      }
      return leaseEnd;
    }
  }

  private static RuntimeException unwrap(Throwable cause) {
    if (cause instanceof RuntimeException exception) {
      return exception;
    }
    return new UnexpectedAttemptFailureException(cause);
  }

  private static Duration until(Instant instant) {
    Duration left = Duration.between(Instant.now(), instant);
    return left.isNegative() ? Duration.ZERO : left;
  }

  private static Duration min(Duration first, Duration second) {
    return first.compareTo(second) <= 0 ? first : second;
  }

  @PreDestroy
  void stop() {
    threads.shutdownNow();
  }

  static class UnexpectedAttemptFailureException extends RuntimeException {
    UnexpectedAttemptFailureException(Throwable cause) {
      super(cause);
    }
  }
}
