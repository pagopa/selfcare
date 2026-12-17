package it.pagopa.selfcare.contractscrm.client;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.quarkus.jackson.JacksonMixin;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import org.openapi.quarkus.onboarding_ms_json.model.OnboardingGet;

@JacksonMixin(OnboardingGet.class)
abstract class OnboardingGetMixin {
  @JsonDeserialize(using = OnboardingDateTimeDeserializer.class)
  abstract OffsetDateTime getCreatedAt();

  @JsonDeserialize(using = OnboardingDateTimeDeserializer.class)
  abstract OffsetDateTime getUpdatedAt();

  @JsonDeserialize(using = OnboardingDateTimeDeserializer.class)
  abstract OffsetDateTime getExpiringDate();

  @JsonDeserialize(using = OnboardingDateTimeDeserializer.class)
  abstract OffsetDateTime getActivatedAt();

  public static class OnboardingDateTimeDeserializer extends JsonDeserializer<OffsetDateTime> {
    // Onboarding uses local timestamps; interpret them as UTC when no offset is supplied.
    private static final DateTimeFormatter FORMATTER =
        new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .optionalStart()
            .appendOffsetId()
            .optionalEnd()
            .parseDefaulting(ChronoField.OFFSET_SECONDS, 0)
            .toFormatter();

    @Override
    public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context)
        throws IOException {
      if (!parser.hasToken(JsonToken.VALUE_STRING)) {
        return context.reportInputMismatch(OffsetDateTime.class, "Expected an ISO date-time string");
      }
      String value = parser.getText();
      try {
        return OffsetDateTime.parse(value, FORMATTER);
      } catch (DateTimeParseException e) {
        throw context.weirdStringException(value, OffsetDateTime.class, "Invalid ISO date-time");
      }
    }
  }
}
