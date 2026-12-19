package com.miniwsa.query.stats;

import java.time.Instant;
import java.util.Objects;

/**
 * What to aggregate: one configuration (or all of them) over the time range {@code [from, to)}.
 *
 * <p>{@code from} is inclusive and {@code to} exclusive, so back-to-back ranges (14:00–15:00, 15:00–16:00)
 * never count an event twice.
 *
 * @param configId the configuration, or {@code null} for all configurations
 * @param from     start of the range, inclusive
 * @param to       end of the range, exclusive; must be after {@code from}
 */
public record StatsQuery(Long configId, Instant from, Instant to) {

    /**
     * A last check in the code. Clients never see these messages: {@link StatsService} checks the parameters first and
     * answers 400.
     */
    public StatsQuery {
        Objects.requireNonNull(from, "from is required");
        Objects.requireNonNull(to, "to is required");
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }
    }
}
