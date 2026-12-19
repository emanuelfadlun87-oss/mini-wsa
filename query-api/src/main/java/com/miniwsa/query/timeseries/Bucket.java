package com.miniwsa.query.timeseries;

import java.time.Instant;

/**
 * One point of a time series: the events of one minute, five minutes or hour.
 *
 * @param start when the bucket begins
 * @param count how many matching events fall in it, possibly 0
 */
public record Bucket(Instant start, long count) {
}
