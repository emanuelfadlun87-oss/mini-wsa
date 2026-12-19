package com.miniwsa.query.timeseries;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** The bucket arithmetic, without a database. */
class TimeSeriesQueryTest {

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    @ParameterizedTest
    @CsvSource({
    /** 14:07:59.999 is in the minute 14:07, the five minutes from 14:05 and the hour 14:00. Never rounded up. */
            "ONE_MINUTE,   2026-05-20T14:07:59.999Z, 2026-05-20T14:07:00Z",
            "FIVE_MINUTES, 2026-05-20T14:07:59.999Z, 2026-05-20T14:05:00Z",
            "ONE_HOUR,     2026-05-20T14:07:59.999Z, 2026-05-20T14:00:00Z",
            "FIVE_MINUTES, 2026-05-20T14:05:00Z,     2026-05-20T14:05:00Z"})
    void aTimeBelongsToTheBucketItRoundsDownTo(Interval interval, Instant time, Instant expected) {
        assertThat(interval.bucketStart(time)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
    /** The count is calculated before the query (for the 400), so it must agree with what the query returns. */
            "2026-05-20T14:00:00Z, 2026-05-20T14:15:00Z,     3", // whole buckets: 14:15 itself is excluded
            "2026-05-20T14:00:00Z, 2026-05-20T14:15:00.001Z, 4",
            "2026-05-20T14:03:00Z, 2026-05-20T14:11:00Z,     3", // partial at both ends: 14:00, 14:05, 14:10
            "2026-05-20T14:03:00Z, 2026-05-20T14:04:00Z,     1"})
    void theBucketCountMatchesTheBucketsReturned(Instant from, Instant to, int expected) {
        assertThat(TimeSeriesQuery.bucketCount(from, to, Interval.FIVE_MINUTES)).isEqualTo(expected);
        assertThat(TimeSeriesRepository.fillGaps(new TimeSeriesQuery(null, from, to, Interval.FIVE_MINUTES), Map.of()))
                .hasSize(expected);
    }

    /** ClickHouse only returns buckets with events; the rest is filled in here. */
    @Test
    void bucketsWithoutEventsGetZero() {
        TimeSeriesQuery query = new TimeSeriesQuery(null, T0, T0.plusSeconds(180), Interval.ONE_MINUTE);

        assertThat(TimeSeriesRepository.fillGaps(query, Map.of(T0.plusSeconds(60), 7L))).containsExactly(
                new Bucket(T0, 0), new Bucket(T0.plusSeconds(60), 7), new Bucket(T0.plusSeconds(120), 0));
    }

    /** One millisecond more starts bucket 1,501. A larger interval makes the same range fine again. */
    @Test
    void allowsAtMost1500Buckets() {
        Instant limit = T0.plus(Duration.ofMinutes(1_500));

        assertThatCode(() -> new TimeSeriesQuery(null, T0, limit, Interval.ONE_MINUTE)).doesNotThrowAnyException();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new TimeSeriesQuery(null, T0, limit.plusMillis(1), Interval.ONE_MINUTE));
        assertThatCode(() -> new TimeSeriesQuery(null, T0, limit.plusMillis(1), Interval.FIVE_MINUTES))
                .doesNotThrowAnyException();
    }

    @Test
    void fromMustBeBeforeTo() {
        assertThatIllegalArgumentException().isThrownBy(() -> new TimeSeriesQuery(null, T0, T0, Interval.ONE_HOUR));
    }
}
