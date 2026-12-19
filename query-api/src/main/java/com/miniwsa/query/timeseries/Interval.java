package com.miniwsa.query.timeseries;

import java.time.Duration;
import java.time.Instant;

/** The bucket sizes a time series can have, with the name each has in the API ({@code interval=5m}). */
public enum Interval {

    ONE_MINUTE("1m", Duration.ofMinutes(1)),
    FIVE_MINUTES("5m", Duration.ofMinutes(5)),
    ONE_HOUR("1h", Duration.ofHours(1));

    private final String label;
    private final Duration length;

    Interval(String label, Duration length) {
        this.label = label;
        this.length = length;
    }

    public String label() {
        return label;
    }

    public Duration length() {
        return length;
    }

    /**
     * The start of the bucket that {@code time} falls in: rounded down on the UTC clock, so 14:03 is in the 14:00
     * bucket for {@code 5m}. The same rounding as ClickHouse's {@code toStartOfInterval}.
     */
    public Instant bucketStart(Instant time) {
        // Example for 5m (300 s): 14:03:20 is 50,600 s into the day → 50,600 / 300 = 168 whole buckets → 168 × 300 =
        // 50,400 s = 14:00. Same idea here, counting the seconds since 1970. floorDiv rounds down
        // also for times before 1970.
        long seconds = length.toSeconds();
        return Instant.ofEpochSecond(Math.floorDiv(time.getEpochSecond(), seconds) * seconds);
    }
}
