package it.pagopa.selfcare.onboarding.worker.activity;

import it.pagopa.selfcare.onboarding.worker.config.WorkerConfig;
import it.pagopa.selfcare.workflow.definition.StepCode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Catalog of the steps this version of the worker can run. */
@ApplicationScoped
public class ActivityRegistry {

  private final Map<StepCode, StepHandler> handlers;
  private final WorkerConfig.Timeouts timeouts;

  public ActivityRegistry(Instance<ActivityGroup> groups, WorkerConfig config) {
    this.handlers = collect(groups);
    this.timeouts = config.timeouts();
  }

  public StepHandler handler(StepCode code) {
    return handlers.get(code);
  }

  /** Longest duration of one attempt. */
  public Duration timeout(StepCode code) {
    return switch (code) {
      case BUILD_CONTRACT, BUILD_ATTACHMENTS -> timeouts.contract();
      case CREATE_AGGREGATES_CSV, CREATE_AGGREGATE_USERS, PROCESS_AGGREGATES ->
          timeouts.aggregates();
      default -> timeouts.step();
    };
  }

  static Map<StepCode, StepHandler> collect(Iterable<ActivityGroup> groups) {
    Map<StepCode, StepHandler> collected = new EnumMap<>(StepCode.class);
    for (ActivityGroup group : groups) {
      group
          .handlers()
          .forEach(
              (code, handler) -> {
                if (collected.put(code, handler) != null) {
                  throw new IllegalStateException("More than one handler for " + code);
                }
              });
    }
    Set<StepCode> missing = EnumSet.allOf(StepCode.class);
    missing.removeAll(collected.keySet());
    if (!missing.isEmpty()) {
      throw new IllegalStateException("No handler for " + missing);
    }
    return collected;
  }
}
