package com.miniwsa.query.sql;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The WHERE clause shared by all the queries.
 *
 * <p>The values are never part of the SQL text, only question marks are: that's what prevents SQL injection.
 */
class EventFilterTest {

    private static final Instant FROM = Instant.ofEpochMilli(1_000);
    private static final Instant TO = Instant.ofEpochMilli(2_000);

    @Test
    void withoutFiltersThereIsNoWhereClause() {
        EventFilter filter = EventFilter.of(null, null, null);

        assertThat(filter.where()).isEmpty();
        assertThat(filter.args()).isEmpty();
    }

    @Test
    void onlyTheGivenFiltersAreInTheClause() {
        EventFilter filter = EventFilter.of(null, FROM, null, null, Action.DENY);

        assertThat(filter.where()).isEqualTo("WHERE timestamp >= fromUnixTimestamp64Milli(?, 'UTC') AND action = ?");
        assertThat(filter.args()).containsExactly(1_000L, "DENY");
    }

    /** JDBC fills the question marks by position, so the order of the values must match. */
    @Test
    void everyValueIsAParameterInTheOrderOfTheClause() {
        EventFilter filter = EventFilter.of(14227L, FROM, TO, Category.INJECTION, Action.DENY);

        assertThat(filter.where()).isEqualTo("WHERE config_id = ?"
                + " AND timestamp >= fromUnixTimestamp64Milli(?, 'UTC')"
                + " AND timestamp < fromUnixTimestamp64Milli(?, 'UTC')"
                + " AND category = ? AND action = ?");
        assertThat(filter.args()).containsExactly(14227L, 1_000L, 2_000L, "INJECTION", "DENY");
    }
}
