package com.miniwsa.query.web;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.common.time.IsoTimestamps;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads the query parameters of one request, the same way for every endpoint, and collects every problem, so a
 * client gets them all in one 400 instead of fixing them one at a time.
 *
 * <p>Parameters arrive as strings (the controllers take them as optional {@code String}s) and are checked here rather
 * than by Spring's type conversion, so a bad value gets our error format instead of Spring's. One instance per
 * request: call the readers, then {@link #throwIfInvalid()}. A reader returns {@code null} (or the default) for a
 * missing or bad value; after {@code throwIfInvalid()} succeeds, a {@code null} means "not given".
 */
public final class QueryParameters {

    public static final String TIMESTAMP_MESSAGE =
            "must be an ISO-8601 timestamp with Z or an offset, e.g. 2026-05-20T14:00:00Z";

    private final List<ValidationError> errors = new ArrayList<>();

    /** {@code configId}: optional, a positive number. */
    public Long configId(String value) {
        if (isMissing(value)) {
            return null;
        }
        try {
            long id = Long.parseLong(value.strip());
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        return error("configId", "must be a positive number");
    }

    /** An ISO-8601 timestamp with {@code Z} or an offset, converted to UTC. */
    public Instant timestamp(String name, String value, boolean required) {
        if (isMissing(value)) {
            return required ? error(name, "is required") : null;
        }
        Instant parsed = IsoTimestamps.parse(value.strip()).orElse(null);
        return parsed != null ? parsed : error(name, TIMESTAMP_MESSAGE);
    }

    /**
     * An optional enum value, by its exact name: case-sensitive like ingestion ({@code deny} is rejected), and the
     * error lists the allowed values, e.g. "must be one of DENY, ALERT, MONITOR".
     */
    public <E extends Enum<E>> E enumValue(String name, String value, Class<E> type) {
        return oneOf(name, value, type, Enum::name, false);
    }

    /**
     * As {@link #enumValue}, for an enum whose values have their own name in the API, such as {@code 5m}. {@code label} says
     * how to get that name from a constant: {@code Enum::name} gives "DENY", {@code Interval::label} gives "5m".
     */
    public <E extends Enum<E>> E oneOf(String name, String value, Class<E> type, Function<E, String> label,
                                       boolean required) {
        if (isMissing(value)) {
            return required ? error(name, "is required") : null;
        }
        for (E constant : type.getEnumConstants()) {
            if (label.apply(constant).equals(value.strip())) {
                return constant;
            }
        }
        String allowed = Arrays.stream(type.getEnumConstants()).map(label).collect(Collectors.joining(", "));
        return error(name, "must be one of " + allowed);
    }

    /**
     * An optional whole number between {@code min} and {@code max}, or {@code defaultValue} when it's not given.
     * Out of range is an error, not silently corrected: a client asking for 500 should learn why it got fewer.
     */
    public int integer(String name, String value, int defaultValue, int min, int max) {
        if (isMissing(value)) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value.strip());
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        error(name, "must be a whole number from %d to %d".formatted(min, max));
        return defaultValue;
    }

    /** When both ends of the range were given and are valid, {@code to} must be after {@code from}. */
    public void checkRange(Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            error("to", "must be after from");
        }
    }

    /** A rule of one endpoint's own: reports {@code message} on the parameter when {@code valid} is false. */
    public void check(boolean valid, String name, String message) {
        if (!valid) {
            error(name, message);
        }
    }

    /** Throws {@link InvalidQueryException} (answered with 400) if any parameter was missing or invalid. */
    public void throwIfInvalid() {
        if (!errors.isEmpty()) {
            throw new InvalidQueryException(errors);
        }
    }

    private static boolean isMissing(String value) {
        return value == null || value.isBlank();
    }

    /**
     * Remembers the error and returns null, so a reader can write {@code return error(...)} in one line. It's
     * generic so it fits every reader's return type (Long, Instant, an enum): null is valid for all of them.
     */
    private <T> T error(String name, String message) {
        errors.add(ValidationError.ofParameter(name, message));
        return null;
    }
}
