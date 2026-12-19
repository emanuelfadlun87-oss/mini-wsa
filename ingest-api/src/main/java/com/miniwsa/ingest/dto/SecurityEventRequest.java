package com.miniwsa.ingest.dto;

import com.miniwsa.domain.Action;
import com.miniwsa.ingest.validation.EnumValue;
import com.miniwsa.ingest.validation.IpAddress;
import com.miniwsa.ingest.validation.IsoTimestamp;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * One event as it arrives in the JSON body of {@code POST /v1/events/ingest}.
 *
 * <p>The timestamp and enum fields are kept as strings on purpose. If {@code action} were typed as
 * {@link Action}, Jackson would fail on "deny" with a generic parse error before validation ran.
 * As strings, they reach the validator, which reports a clear error for each field.
 *
 * <p>{@code @Valid} on {@code rule} and {@code geoLocation} means "check the annotations inside it too"; without it,
 * validation would stop at this level. A field without {@code @NotBlank} or {@code @NotNull} is optional.
 *
 * <p>Every free text has a maximum length. Kafka refuses a message over 1 MB, and without limits such an event would get
 * a 503 "please retry" that can never work. With them, the largest possible event is about 170 KB, and a longer text gets
 * a clear 400. The other strings (timestamp, clientIp, the enums) are already limited by their format.
 *
 * <p>Numbers use boxed types so a missing value is {@code null} and {@code @NotNull} can catch it.
 */
public record SecurityEventRequest(
        @NotBlank(message = "is required") @Size(max = SHORT_TEXT, message = TOO_LONG) String eventId,
        @NotBlank(message = "is required") @IsoTimestamp String timestamp,
        @NotNull(message = "is required") @Positive Long configId,
        @Size(max = SHORT_TEXT, message = TOO_LONG) String policyId,
        @NotBlank(message = "is required") @IpAddress String clientIp,
        @NotBlank(message = "is required") @Size(max = SHORT_TEXT, message = TOO_LONG) String hostname,
        @NotBlank(message = "is required") @Size(max = LONG_TEXT, message = TOO_LONG) String path,
        @NotBlank(message = "is required") @Size(max = SHORT_TEXT, message = TOO_LONG) String method,
        @Min(value = 100, message = NOT_A_STATUS) @Max(value = 599, message = NOT_A_STATUS) Integer statusCode,
        @Size(max = LONG_TEXT, message = TOO_LONG) String userAgent,
        @NotNull(message = "is required") @Valid RuleRequest rule,
        @NotBlank(message = "is required") @EnumValue(Action.class) String action,
        @Valid GeoLocationRequest geoLocation,
        @PositiveOrZero Long requestSize,
        @PositiveOrZero Long responseSize) {

    /** Characters allowed in an id, a name or a hostname. */
    static final int SHORT_TEXT = 256;

    /** Characters allowed where a real attack can be long: servers usually accept about 8 KB for a URL or a header. */
    static final int LONG_TEXT = 8_192;

    /** Jakarta Validation replaces {@code {max}} with the limit of the annotation. */
    static final String TOO_LONG = "must be at most {max} characters";

    private static final String NOT_A_STATUS = "must be between 100 and 599";
}
