package com.miniwsa.common.time;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * The one rule both APIs use for timestamps they receive: ISO-8601 with a {@code Z} or an offset, e.g.
 * "2026-05-20T14:32:10Z" or "2026-05-20T16:32:10+02:00", converted to a UTC instant. A date-time without a zone
 * ("2026-05-20T14:32:10") is rejected: we couldn't know which moment it means.
 */
public final class IsoTimestamps {

    private IsoTimestamps() {
    }

    public static Optional<Instant> parse(String value) {
        try {
            return Optional.of(OffsetDateTime.parse(value).toInstant());
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
