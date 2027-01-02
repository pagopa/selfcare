package it.pagopa.selfcare.onboarding.entity;

import java.time.Instant;
import lombok.Data;

/**
 * Operation accepted on an onboarding run by the worker and not applied yet. Values are plain
 * strings, so that an unknown one never prevents reading the onboarding.
 */
@Data
public class PendingCommand {

  private Integer schemaVersion;
  private String commandId;
  private String event;
  private String state;
  private Long expectedRevision;
  private String recordedStatus;
  private String correlationId;
  private Instant recordedAt;
}
