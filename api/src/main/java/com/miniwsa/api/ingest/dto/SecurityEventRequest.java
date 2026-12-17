package com.miniwsa.api.ingest.dto;

import com.miniwsa.api.validation.EnumValue;
import com.miniwsa.api.validation.IpAddress;
import com.miniwsa.api.validation.IsoTimestamp;
import com.miniwsa.domain.Action;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * One event as it arrives in the JSON body of {@code POST /v1/events/ingest}.
 *
 * <p>The timestamp and enum fields are kept as strings on purpose. If {@code action} were typed as
 * {@link Action}, Jackson would fail on "deny" with a generic parse error before validation ran.
 * As strings, they reach the validator, which reports a clear error for each field.
 *
 * <p>Numbers use boxed types so a missing value is {@code null} and {@code @NotNull} can catch it.
 */
public record SecurityEventRequest(
        @NotBlank(message = "is required") String eventId,
        @NotBlank(message = "is required") @IsoTimestamp String timestamp,
        @NotNull(message = "is required") @Positive Long configId,
        String policyId,
        @NotBlank(message = "is required") @IpAddress String clientIp,
        @NotBlank(message = "is required") String hostname,
        @NotBlank(message = "is required") String path,
        @NotBlank(message = "is required") String method,
        @PositiveOrZero Integer statusCode,
        String userAgent,
        @NotNull(message = "is required") @Valid RuleRequest rule,
        @NotBlank(message = "is required") @EnumValue(Action.class) String action,
        @Valid GeoLocationRequest geoLocation,
        @PositiveOrZero Long requestSize,
        @PositiveOrZero Long responseSize) {
}
