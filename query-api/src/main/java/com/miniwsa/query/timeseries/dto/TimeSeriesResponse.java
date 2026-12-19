package com.miniwsa.query.timeseries.dto;

import com.miniwsa.query.timeseries.Bucket;
import com.miniwsa.query.timeseries.TimeSeriesQuery;

import java.time.Instant;
import java.util.List;

/**
 * The JSON of {@code GET /v1/stats/timeseries}: one point per bucket in time order, empty ones included, ready to
 * draw as a line chart.
 *
 * @param configId the configuration asked for, or {@code null} when the counts cover all configurations
 * @param interval the bucket size as the client wrote it, e.g. "5m"
 */
public record TimeSeriesResponse(Long configId, TimeRange timeRange, String interval, List<Point> buckets) {

    /** {@code from} inclusive, {@code to} exclusive, as in the summary. */
    public record TimeRange(Instant from, Instant to) {
    }

    /** {@code timestamp} is the bucket's start. */
    public record Point(Instant timestamp, long count) {
    }

    /**
     * Builds the JSON body from the query and its result. It repeats the range and the interval, so the response can be
     * read on its own.
     */
    public static TimeSeriesResponse of(TimeSeriesQuery query, List<Bucket> buckets) {
        return new TimeSeriesResponse(
                query.configId(),
                new TimeRange(query.from(), query.to()),
                query.interval().label(),
                buckets.stream().map(b -> new Point(b.start(), b.count())).toList());
    }
}
