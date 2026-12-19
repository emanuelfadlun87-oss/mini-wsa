package com.miniwsa.query.samples;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;

import java.time.Instant;

/**
 * Which events to list, and which page of them. Every filter is optional ({@code null} = not filtered on).
 *
 * @param configId the configuration, or {@code null} for all
 * @param from     start of the range, inclusive, or {@code null} for no lower bound
 * @param to       end of the range, exclusive, or {@code null} for no upper bound; after {@code from} if both are given
 * @param category the rule category, or {@code null} for all
 * @param action   the action taken, or {@code null} for all
 * @param limit    how many events per page, 1 to {@value #MAX_LIMIT}
 * @param offset   how many matching events to skip, 0 to {@value #MAX_OFFSET}
 */
public record SamplesQuery(Long configId, Instant from, Instant to, Category category, Action action,
                           int limit, int offset) {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    /**
     * Deep offsets are the expensive case: ClickHouse must find and skip every earlier row. The cap protects it;
     * keyset pagination (continue after the last event seen) would remove the need for it.
     */
    public static final int MAX_OFFSET = 10_000;

    // The service already checked these and answered 400. This is the last line of defence: a wrong query can't exist,
    // whoever creates it (a test, a future endpoint).
    public SamplesQuery {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        if (offset < 0 || offset > MAX_OFFSET) {
            throw new IllegalArgumentException("offset must be between 0 and " + MAX_OFFSET);
        }
        if (from != null && to != null && !from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }
    }
}
