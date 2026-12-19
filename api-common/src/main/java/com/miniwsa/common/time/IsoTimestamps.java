package com.miniwsa.common.time;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * The one rule both APIs use for timestamps they receive: ISO-8601 with a {@code Z} or an offset, e.g.
 * "2026-05-20T14:32:10Z" or "2026-05-20T16:32:10+02:00", converted to a UTC instant. A date-time without a zone
 * ("2026-05-20T14:32:10") is rejected: we couldn't know which moment it means.
 *
 * <p>The year must have four digits (0000 to 9999). Java also reads years up to 999,999,999, which nobody means and which
 * overflow when they're converted to milliseconds.
 */
public final class IsoTimestamps {

    private static final Instant EARLIEST = Instant.parse("0000-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999999Z");

    private IsoTimestamps() {
    }

    /**
     * Optional.empty() means "not a valid timestamp". The callers decide what to do with it: they turn it into an error for
     * the client, so a bad value is an expected result here, not an exception.
     */
    public static Optional<Instant> parse(String value) {
        try {
            // OffsetDateTime insists on a zone (Z or +02:00). toInstant() then drops it: 16:32+02:00 and 14:32Z become the
            // same instant. From here on, the whole system works in UTC.
            Instant instant = OffsetDateTime.parse(value).toInstant();
            return instant.isBefore(EARLIEST) || instant.isAfter(LATEST) ? Optional.empty() : Optional.of(instant);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
