package com.miniwsa.query.web;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.common.time.IsoTimestamps;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads the query parameters of one request, the same way for every endpoint, and collects every problem, so a
 * client gets them all in one 400 instead of fixing them one at a time.
 *
 * <p>Parameters arrive as strings (the controllers take them as optional {@code String}s) and are checked here rather
 * than by Spring's type conversion, so a bad value gets our error format instead of Spring's. One instance per
 * request: call the readers, then {@link #throwIfInvalid()}. A reader returns {@code null} for a missing or bad value;
 * after {@code throwIfInvalid()} succeeds, a {@code null} means "not given".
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

    /** When both ends of the range were given and are valid, {@code to} must be after {@code from}. */
    public void checkRange(Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            error("to", "must be after from");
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

    private <T> T error(String name, String message) {
        errors.add(ValidationError.ofParameter(name, message));
        return null;
    }
}
