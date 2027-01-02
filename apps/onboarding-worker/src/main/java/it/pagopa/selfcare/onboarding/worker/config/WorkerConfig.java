package it.pagopa.selfcare.onboarding.worker.config;

import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import java.time.Duration;

@ConfigMapping(prefix = "onboarding-worker")
public interface WorkerConfig {

  /** Nothing is claimed while paused. Work already accepted stays in the queue. */
  @WithDefault("true")
  boolean paused();

  @WithDefault("1S")
  Duration pollInterval();

  /** Executions run at the same time by one replica. */
  @WithDefault("4")
  int concurrency();

  @WithDefault("60S")
  Duration leaseDuration();

  /** Leases lost on the same step before an incident is opened. */
  @WithDefault("3")
  int maxLeaseExpiries();

  /** Longest time a transition can take, waiting for children excluded. */
  @WithDefault("6H")
  Duration maxTransitionDuration();

  /**
   * Time a mismatch between command and onboarding must last before it is believed. Cosmos DB is
   * read with session consistency: a worker can see the onboarding as it was before the command.
   */
  @WithDefault("10S")
  Duration mismatchConfirmation();

  /** Time left to the running steps at shutdown. Must be shorter than the container one. */
  @WithDefault("25S")
  Duration shutdownGrace();

  /** Recorded in the history of every attempt. */
  @WithDefault("local")
  String revision();

  @WithDefault("60S")
  Duration backlogReportInterval();

  Retry retry();

  Timeouts timeouts();

  Children children();

  Recovery recovery();

  interface Retry {
    @WithDefault("5")
    int maxAttempts();

    @WithDefault("5S")
    Duration firstInterval();

    @WithDefault("5")
    int backoffCoefficient();

    @WithDefault("15M")
    Duration maxInterval();
  }

  /** Must stay longer than the HTTP timeouts, so that a call ends before its step does. */
  interface Timeouts {
    @WithDefault("3M")
    Duration step();

    @WithDefault("5M")
    Duration contract();

    @WithDefault("30M")
    Duration aggregates();
  }

  interface Children {
    @WithDefault("5")
    int batchSize();

    @WithDefault("2S")
    Duration batchDelay();

    @WithDefault("5S")
    Duration pollInterval();

    /** After this time the children still open count as failed for the parent. */
    @WithDefault("24H")
    Duration maxWait();
  }

  interface Recovery {
    @WithDefault("30S")
    Duration interval();

    /** Commands more recent than this are left to onboarding-ms. */
    @WithDefault("1M")
    Duration grace();

    /** Covers late writes and clock differences. */
    @WithDefault("10M")
    Duration overlap();

    /** Must be longer than the signature lease of onboarding-ms. */
    @WithDefault("5M")
    Duration preparingGrace();

    @WithDefault("200")
    int pageSize();
  }
}
