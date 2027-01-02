package it.pagopa.selfcare.workflow.definition;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Strict JSON reader. The mappers of the applications ignore unknown fields, so they must not be
 * used to read a definition.
 */
public final class WorkflowDefinitionJson {

  /** Larger than the 16 current definitions by an order of magnitude. */
  public static final int MAX_LENGTH = 64 * 1024;

  private static final ObjectMapper MAPPER =
      JsonMapper.builder()
          .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
          .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .build();

  private WorkflowDefinitionJson() {}

  /**
   * Reads the document without checking the workflow rules: see {@link WorkflowDefinitionValidator}.
   *
   * @throws InvalidWorkflowDefinitionException if a field, a name or a type is unknown
   */
  public static WorkflowDefinition read(String json) {
    if (json == null || json.isBlank()) {
      throw invalid("$", "document is empty");
    }
    if (json.length() > MAX_LENGTH) {
      throw invalid("$", "document is longer than " + MAX_LENGTH + " characters");
    }
    try {
      WorkflowDefinition definition = MAPPER.readValue(json, WorkflowDefinition.class);
      if (definition == null) {
        throw invalid("$", "document is empty");
      }
      return definition;
    } catch (JsonMappingException exception) {
      throw invalid(path(exception), "unknown field, unknown name or wrong type");
    } catch (JsonProcessingException exception) {
      throw invalid("$", "malformed JSON");
    } catch (NullPointerException exception) {
      // List.copyOf refuses null elements.
      throw invalid("$", "null elements are not allowed");
    }
  }

  public static String write(WorkflowDefinition definition) {
    try {
      return MAPPER.writeValueAsString(definition);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Cannot serialize the workflow definition", exception);
    }
  }

  private static String path(JsonMappingException exception) {
    return exception.getPath().stream()
        .map(
            reference ->
                reference.getFieldName() == null
                    ? "[" + reference.getIndex() + "]"
                    : "." + reference.getFieldName())
        .collect(Collectors.joining("", "$", ""));
  }

  private static InvalidWorkflowDefinitionException invalid(String path, String message) {
    return new InvalidWorkflowDefinitionException(
        List.of(new InvalidWorkflowDefinitionException.Violation(1, path, message)));
  }
}
