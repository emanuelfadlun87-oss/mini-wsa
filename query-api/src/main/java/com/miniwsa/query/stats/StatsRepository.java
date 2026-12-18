package com.miniwsa.query.stats;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.query.stats.StatsSummary.ActionCount;
import com.miniwsa.query.stats.StatsSummary.AttackerStats;
import com.miniwsa.query.stats.StatsSummary.CategoryStats;
import com.miniwsa.query.stats.StatsSummary.PathCount;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the stats summary from the ClickHouse table {@code security_events}, with plain SQL.
 *
 * <p>Every query reads {@code FROM security_events FINAL WHERE <range filter>}:
 * <ul>
 *   <li><b>{@code FINAL}</b> makes ClickHouse collapse rows with the same sorting key while reading, so an event
 *       stored twice (a retry, a replayed micro-batch) that hasn't been merged yet counts once.</li>
 *   <li><b>The filter is on the start of the sorting key</b> ({@code config_id, timestamp}), so ClickHouse reads
 *       only the partitions (days) and the index ranges of the requested configuration and time range. That also
 *       keeps the cost of {@code FINAL} limited to the data the query needs.</li>
 * </ul>
 *
 * <p>Times are passed as epoch milliseconds and converted by ClickHouse ({@code fromUnixTimestamp64Milli}), so the
 * result doesn't depend on the time zone of the API's JVM or of the driver.
 *
 * <p>Five small queries rather than one: each is simple to read and runs in milliseconds. They don't run in one
 * snapshot, so an event arriving in between can make the total and the lists differ by a few events; for a
 * dashboard that refreshes every few seconds that's acceptable. (One query with {@code GROUPING SETS} would avoid
 * it, at the cost of harder SQL.)
 *
 * <p>Plain JDBC rather than an ORM: the queries are ClickHouse-specific ({@code FINAL}), there's nothing to write,
 * and the SQL is the clearest description of what's computed.
 */
@Repository
public class StatsRepository {

    /** How many attackers and paths the summary lists. */
    static final int TOP_N = 10;

    private final JdbcTemplate jdbc;

    public StatsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public StatsSummary summarize(StatsQuery query) {
        Filter filter = Filter.of(query);
        return new StatsSummary(
                totalEvents(filter),
                byCategory(filter),
                byAction(filter),
                topAttackers(filter),
                topTargetedPaths(filter));
    }

    private long totalEvents(Filter filter) {
        Long total = jdbc.queryForObject(
                "SELECT count() FROM security_events FINAL WHERE " + filter.sql(),
                Long.class, filter.args());
        return total == null ? 0 : total;
    }

    private List<CategoryStats> byCategory(Filter filter) {
        return jdbc.query("""
                        SELECT category, count() AS events, avg(threat_score) AS avg_score
                        FROM security_events FINAL
                        WHERE %s
                        GROUP BY category
                        ORDER BY events DESC, category
                        """.formatted(filter.sql()),
                (row, i) -> new CategoryStats(
                        Category.valueOf(row.getString("category")), row.getLong("events"), row.getDouble("avg_score")),
                filter.args());
    }

    private List<ActionCount> byAction(Filter filter) {
        return jdbc.query("""
                        SELECT action, count() AS events
                        FROM security_events FINAL
                        WHERE %s
                        GROUP BY action
                        ORDER BY events DESC, action
                        """.formatted(filter.sql()),
                (row, i) -> new ActionCount(Action.valueOf(row.getString("action")), row.getLong("events")),
                filter.args());
    }

    private List<AttackerStats> topAttackers(Filter filter) {
        return jdbc.query("""
                        SELECT client_ip, count() AS events, avg(threat_score) AS avg_score
                        FROM security_events FINAL
                        WHERE %s
                        GROUP BY client_ip
                        ORDER BY events DESC, client_ip
                        LIMIT %d
                        """.formatted(filter.sql(), TOP_N),
                (row, i) -> new AttackerStats(
                        row.getString("client_ip"), row.getLong("events"), row.getDouble("avg_score")),
                filter.args());
    }

    private List<PathCount> topTargetedPaths(Filter filter) {
        return jdbc.query("""
                        SELECT path, count() AS events
                        FROM security_events FINAL
                        WHERE %s
                        GROUP BY path
                        ORDER BY events DESC, path
                        LIMIT %d
                        """.formatted(filter.sql(), TOP_N),
                (row, i) -> new PathCount(row.getString("path"), row.getLong("events")),
                filter.args());
    }

    /**
     * The WHERE clause shared by all queries, with its parameters. Only these fixed SQL fragments are put into the
     * query text; every value from the request is a {@code ?} parameter, so there's no SQL injection.
     */
    private record Filter(String sql, Object[] args) {

        static Filter of(StatsQuery query) {
            List<String> conditions = new ArrayList<>();
            List<Object> args = new ArrayList<>();
            if (query.configId() != null) {
                conditions.add("config_id = ?");
                args.add(query.configId());
            }
            conditions.add("timestamp >= fromUnixTimestamp64Milli(?, 'UTC')");
            args.add(query.from().toEpochMilli());
            conditions.add("timestamp < fromUnixTimestamp64Milli(?, 'UTC')");
            args.add(query.to().toEpochMilli());
            return new Filter(String.join(" AND ", conditions), args.toArray());
        }
    }
}
