package it.pagopa.selfcare.workflow.plan;

import it.pagopa.selfcare.workflow.definition.WorkflowDefinition;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * The 16 current workflows as JSON, ready to be published through {@code product}. The files omit
 * {@code tenantId}, which depends on where they are published.
 */
public final class BundledDefinitions {

  private BundledDefinitions() {}

  public static WorkflowDefinition load(String tenantId, WorkflowFamily family) {
    String resource = "/workflow-definitions/" + JavaWorkflowPlans.definitionId(family) + ".json";
    try (InputStream input = BundledDefinitions.class.getResourceAsStream(resource)) {
      if (input == null) {
        throw new IllegalStateException("Missing resource " + resource);
      }
      WorkflowDefinition template =
          WorkflowDefinitionJson.read(new String(input.readAllBytes(), StandardCharsets.UTF_8));
      return new WorkflowDefinition(
          template.schemaVersion(),
          tenantId,
          template.definitionId(),
          template.definitionVersion(),
          template.workflowType(),
          template.entryStates(),
          template.transitions());
    } catch (IOException exception) {
      throw new UncheckedIOException("Cannot read " + resource, exception);
    }
  }
}
