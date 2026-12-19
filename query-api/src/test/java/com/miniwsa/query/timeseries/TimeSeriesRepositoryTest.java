package com.miniwsa.query.timeseries;

import com.miniwsa.query.ClickHouseTestSupport;
import com.miniwsa.query.stats.StatsQuery;
import com.miniwsa.query.stats.StatsRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the time-series SQL against a real ClickHouse, with merges stopped so duplicates really exist. */
@Testcontainers
class TimeSeriesRepositoryTest {

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    private static JdbcTemplate jdbc;
    private static TimeSeriesRepository repository;

    /** No Spring: the repository is created by hand, with a connection to the container. */
    @BeforeAll
    static void connect() {
        jdbc = ClickHouseTestSupport.jdbcTemplate(clickHouse);
        repository = new TimeSeriesRepository(jdbc);
    }

    /** Every test starts with an empty table. */
    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    @Test
    void countsEventsPerBucketWithZeroForAQuietOne() {
        insert("a", 1, T0.plusSeconds(60));
        insert("b", 1, T0.plusSeconds(180));
        insert("c", 1, T0.plusSeconds(300).minusMillis(1)); // the last millisecond of the first bucket
        insert("d", 1, T0.plusSeconds(600));                // the first instant of the third

        assertThat(repository.countPerBucket(query(null, T0, T0.plusSeconds(900), Interval.FIVE_MINUTES)))
                .containsExactly(
                        new Bucket(T0, 3),
                        new Bucket(T0.plusSeconds(300), 0),
                        new Bucket(T0.plusSeconds(600), 1));
    }

    /** The range starts and ends in the middle of a bucket: 14:02 to 14:07. */
    @Test
    void partialBucketsCountOnlyEventsInsideTheRange() {
        Instant from = T0.plusSeconds(120);
        Instant to = T0.plusSeconds(420);
        insert("before", 1, from.minusMillis(1));
        insert("at-from", 1, from);
        insert("last", 1, to.minusMillis(1));
        insert("at-to", 1, to);

        assertThat(repository.countPerBucket(query(null, from, to, Interval.FIVE_MINUTES)))
                .containsExactly(new Bucket(T0, 1), new Bucket(T0.plusSeconds(300), 1));
    }

    @Test
    void filtersOnTheConfigurationOrCountsAll() {
        insert("one", 1, T0);
        insert("two", 2, T0);

        assertThat(repository.countPerBucket(query(1L, T0, T0.plusSeconds(60), Interval.ONE_MINUTE)))
                .containsExactly(new Bucket(T0, 1));
        assertThat(repository.countPerBucket(query(null, T0, T0.plusSeconds(60), Interval.ONE_MINUTE)))
                .containsExactly(new Bucket(T0, 2));
    }

    /** This is what FINAL is for: two rows in the table, one event in the chart. */
    @Test
    void anEventStoredTwiceCountsOnce() {
        insert("dup", 1, T0);
        insert("dup", 1, T0);

        assertThat(jdbc.queryForObject("SELECT count() FROM security_events", Long.class))
                .as("both copies are really stored").isEqualTo(2);
        assertThat(repository.countPerBucket(query(null, T0, T0.plusSeconds(60), Interval.ONE_MINUTE)))
                .containsExactly(new Bucket(T0, 1));
    }

    /** Also shows that ClickHouse and {@link Interval#bucketStart} round alike: a mismatch would lose events. */
    @ParameterizedTest
    @EnumSource(Interval.class)
    void theBucketsAddUpToTheSummaryTotal(Interval interval) {
        Instant from = T0.minus(Duration.ofMinutes(37));
        Instant to = T0.plus(Duration.ofMinutes(95));
        for (int i = 0; i < 40; i++) {
            insert("e" + i, 1, from.plus(Duration.ofSeconds(i * 211L))); // 0 to 137 minutes: some fall after to
        }

        long sum = repository.countPerBucket(query(1L, from, to, interval)).stream().mapToLong(Bucket::count).sum();

        assertThat(sum).isBetween(1L, 39L)
                .isEqualTo(new StatsRepository(jdbc).summarize(new StatsQuery(1L, from, to)).totalEvents());
    }

    @Test
    void aRangeWithoutEventsIsAllZeros() {
        assertThat(repository.countPerBucket(query(null, T0, T0.plusSeconds(7_200), Interval.ONE_HOUR)))
                .containsExactly(new Bucket(T0, 0), new Bucket(T0.plusSeconds(3_600), 0));
    }

    private static TimeSeriesQuery query(Long configId, Instant from, Instant to, Interval interval) {
        return new TimeSeriesQuery(configId, from, to, interval);
    }

    private static void insert(String eventId, long configId, Instant timestamp) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, timestamp, "203.0.113.1", "/", "BOT", "ALERT", 20);
    }
}
