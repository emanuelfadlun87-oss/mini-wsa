package com.miniwsa.query.timeseries;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Which events to count, and in buckets of what size.
 *
 * @param configId the configuration, or {@code null} for all
 * @param from     start of the range, inclusive
 * @param to       end of the range, exclusive; after {@code from}
 * @param interval the bucket size; the range may span at most {@value #MAX_BUCKETS} buckets
 */
public record TimeSeriesQuery(Long configId, Instant from, Instant to, Interval interval) {

    /** More points than a line chart can show, and a bound on the response: a year in minutes would be 525,600. */
    public static final int MAX_BUCKETS = 1_500;

    public TimeSeriesQuery {
        Objects.requireNonNull(from, "from is required");
        Objects.requireNonNull(to, "to is required");
        Objects.requireNonNull(interval, "interval is required");
        if (!from.isBefore(to)) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (bucketCount(from, to, interval) > MAX_BUCKETS) {
            throw new IllegalArgumentException("the range must span at most " + MAX_BUCKETS + " buckets");
        }
    }

    /** How many buckets {@code [from, to)} touches, the partial ones at either end included. */
    public static long bucketCount(Instant from, Instant to, Interval interval) {
        // to is exclusive: a range that ends exactly on a bucket's start doesn't touch that bucket.
        // Example: [14:03, 14:10) with 5m touches the 14:00 and 14:05 buckets. From 14:00 to just before 14:10 there is one
        // whole interval, plus the bucket that was started: 2.
        Duration untilLastInstant = Duration.between(interval.bucketStart(from), to).minusNanos(1);
        return untilLastInstant.dividedBy(interval.length()) + 1;
    }
}
