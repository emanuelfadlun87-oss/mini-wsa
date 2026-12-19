package com.miniwsa.query.timeseries;

import com.miniwsa.query.sql.EventFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Counts events per time bucket in ClickHouse. {@code FINAL} counts an event stored twice once, as in the stats.
 *
 * <p>GROUP BY only returns buckets that have events. The empty ones are added here with a count of 0: without them, a
 * line chart would draw a straight line over a quiet period. (ClickHouse could add them with {@code ORDER BY ... WITH
 * FILL}; in Java it's a plain function, tested without a database.)
 */
@Repository
public class TimeSeriesRepository {

    private final JdbcTemplate jdbc;

    public TimeSeriesRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every bucket the range touches, in time order. The first and last count only events inside the range. */
    public List<Bucket> countPerBucket(TimeSeriesQuery query) {
        EventFilter filter = EventFilter.of(query.configId(), query.from(), query.to());
        // Bucket start → count, only for the buckets that have events. No ORDER BY: fillGaps puts them in time order.
        Map<Instant, Long> counts = new HashMap<>();
        // The interval's seconds come from our enum, never from the request text, so formatting them in is safe.
        jdbc.query("""
                        SELECT toUnixTimestamp(toStartOfInterval(timestamp, INTERVAL %d SECOND, 'UTC')) AS bucket,
                               count() AS events
                        FROM security_events FINAL
                        %s
                        GROUP BY bucket
                        """.formatted(query.interval().length().toSeconds(), filter.where()),
                row -> {
                    counts.put(Instant.ofEpochSecond(row.getLong("bucket")), row.getLong("events"));
                },
                filter.args());
        return fillGaps(query, counts);
    }

    /** One bucket per interval over the whole range, with 0 where {@code counts} has nothing. */
    static List<Bucket> fillGaps(TimeSeriesQuery query, Map<Instant, Long> counts) {
        List<Bucket> buckets = new ArrayList<>();
        // Walk over the range one interval at a time, and look up each bucket. Not in the map = no events = 0.
        Instant start = query.interval().bucketStart(query.from());
        while (start.isBefore(query.to())) {
            buckets.add(new Bucket(start, counts.getOrDefault(start, 0L)));
            start = start.plus(query.interval().length());
        }
        return buckets;
    }
}
