package it.pagopa.selfcare.workflow.execution;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** Stable identifiers: the same operation always produces the same ID. */
public final class WorkflowIds {

  private WorkflowIds() {}

  public static String commandId(String onboardingId, CommandEvent event) {
    if (event == CommandEvent.SIGNATURE_RECORDED) {
      throw new IllegalArgumentException("A signature needs its signing step");
    }
    return onboardingId + "-" + event.label();
  }

  /**
   * @param signingStep number of signatures on the document, starting from 1. It distinguishes two
   *     valid signatures in the same status from a repeated delivery of the first.
   */
  public static String signatureCommandId(String onboardingId, int signingStep) {
    return onboardingId + "-" + CommandEvent.SIGNATURE_RECORDED.label() + "-" + signingStep;
  }

  public static String executionId(String tenantId, String onboardingId, String commandId) {
    return tenantId + ":" + onboardingId + ":" + commandId;
  }

  /** ID of the child onboarding of an aggregate. It never contains the tax code in clear text. */
  public static String childOnboardingId(
      String parentId, String aggregateTaxCode, String subunitCode) {
    MessageDigest digest = sha256();
    update(digest, parentId);
    update(digest, aggregateTaxCode);
    update(digest, subunitCode);
    ByteBuffer hash = ByteBuffer.wrap(digest.digest());
    return new UUID(hash.getLong(), hash.getLong()).toString();
  }

  /** The length avoids collisions between different splits of the same characters. */
  private static void update(MessageDigest digest, String value) {
    byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(value == null ? -1 : bytes.length).array());
    digest.update(bytes);
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
