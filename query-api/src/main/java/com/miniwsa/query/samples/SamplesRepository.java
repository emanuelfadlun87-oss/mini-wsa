package com.miniwsa.query.samples;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads individual enriched events from ClickHouse, newest first, with two queries: the {@code total} that match,
 * and one page of them.
 *
 * <ul>
 *   <li><b>{@code FINAL}</b> collapses copies of an event that ClickHouse hasn't merged yet, so a retried event is
 *       listed and counted once (as in the stats).</li>
 *   <li><b>{@code ORDER BY timestamp DESC, event_id DESC}</b>: newest first, and {@code event_id} breaks ties, so
 *       the order is the same on every request and consecutive pages never overlap or skip an event.</li>
 *   <li><b>The WHERE clause holds only the filters that were given.</b> Every value is a {@code ?} parameter. With a
 *       {@code configId}, ClickHouse can use the sorting key {@code (config_id, timestamp, ...)} to read only that
 *       configuration and stop early.</li>
 * </ul>
 *
 * <p>The two queries don't run in one snapshot: an event stored in between can make {@code total} differ by a few
 * from what paging sees. Fine for browsing samples.
 */
@Repository
public class SamplesRepository {

    /** Times are read as epoch milliseconds, like they're written, so no time zone is involved. */
    private static final String COLUMNS = """
            event_id, toUnixTimestamp64Milli(timestamp) AS timestamp_ms,
            toUnixTimestamp64Milli(received_at) AS received_at_ms, config_id, policy_id, client_ip, hostname, path,
            method, status_code, user_agent, rule_id, rule_name, rule_message, severity, category, action, country,
            city, request_size, response_size, attack_type, threat_score""";

    private final JdbcTemplate jdbc;

    public SamplesRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SamplesPage find(SamplesQuery query) {
        Filter filter = Filter.of(query);
        Long total = jdbc.queryForObject("SELECT count() FROM security_events FINAL" + filter.sql(), Long.class,
                filter.args());
        if (total == null || total == 0) {
            return new SamplesPage(0, List.of());
        }
        // limit and offset are ints checked by SamplesQuery (1–100, 0–10,000), so formatting them in is safe.
        List<EnrichedEvent> events = jdbc.query("""
                        SELECT %s
                        FROM security_events FINAL%s
                        ORDER BY timestamp DESC, event_id DESC
                        LIMIT %d OFFSET %d
                        """.formatted(COLUMNS, filter.sql(), query.limit(), query.offset()),
                EVENT, filter.args());
        return new SamplesPage(total, events);
    }

    /** One row back into the domain record the stream processor stored it from. */
    private static final RowMapper<EnrichedEvent> EVENT = (row, i) -> {
        String country = row.getString("country");
        String city = row.getString("city");
        SecurityEvent event = new SecurityEvent(
                row.getString("event_id"),
                Instant.ofEpochMilli(row.getLong("timestamp_ms")),
                row.getLong("config_id"),
                row.getString("policy_id"),
                row.getString("client_ip"),
                row.getString("hostname"),
                row.getString("path"),
                row.getString("method"),
                nullableInt(row, "status_code"),
                row.getString("user_agent"),
                new Rule(row.getString("rule_id"), row.getString("rule_name"), row.getString("rule_message"),
                        Severity.valueOf(row.getString("severity")), Category.valueOf(row.getString("category"))),
                Action.valueOf(row.getString("action")),
                country == null && city == null ? null : new GeoLocation(country, city),
                nullableLong(row, "request_size"),
                nullableLong(row, "response_size"),
                Instant.ofEpochMilli(row.getLong("received_at_ms")));
        return new EnrichedEvent(event, row.getString("attack_type"), row.getInt("threat_score"));
    };

    /** JDBC's {@code getInt} returns 0 for NULL; {@code wasNull} tells the two apart. */
    private static Integer nullableInt(ResultSet row, String column) throws SQLException {
        int value = row.getInt(column);
        return row.wasNull() ? null : value;
    }

    private static Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    /**
     * The WHERE clause for the filters that were given (empty when none were), with its parameters. Only fixed SQL
     * fragments go into the query text; every value from the request is a {@code ?} parameter.
     */
    private record Filter(String sql, Object[] args) {

        static Filter of(SamplesQuery query) {
            List<String> conditions = new ArrayList<>();
            List<Object> args = new ArrayList<>();
            if (query.configId() != null) {
                conditions.add("config_id = ?");
                args.add(query.configId());
            }
            if (query.from() != null) {
                conditions.add("timestamp >= fromUnixTimestamp64Milli(?, 'UTC')");
                args.add(query.from().toEpochMilli());
            }
            if (query.to() != null) {
                conditions.add("timestamp < fromUnixTimestamp64Milli(?, 'UTC')");
                args.add(query.to().toEpochMilli());
            }
            if (query.category() != null) {
                conditions.add("category = ?");
                args.add(query.category().name());
            }
            if (query.action() != null) {
                conditions.add("action = ?");
                args.add(query.action().name());
            }
            String sql = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
            return new Filter(sql, args.toArray());
        }
    }
}
