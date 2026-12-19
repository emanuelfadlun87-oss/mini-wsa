package com.miniwsa.query.timeseries;

import com.miniwsa.query.timeseries.dto.TimeSeriesResponse;
import com.miniwsa.query.web.QueryParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;

/**
 * Checks the query parameters, counts the events per bucket in ClickHouse and shapes the response.
 */
@Service
public class TimeSeriesService {

    /** {@link Locale#ROOT}: the same "1,500" whatever the server's language. */
    private static final String TOO_MANY_BUCKETS = String.format(Locale.ROOT,
            "gives more than %,d points for this range; use a larger interval or a shorter range",
            TimeSeriesQuery.MAX_BUCKETS);

    private final TimeSeriesRepository repository;

    public TimeSeriesService(TimeSeriesRepository repository) {
        this.repository = repository;
    }

    public TimeSeriesResponse timeSeries(String configId, String from, String to, String interval) {
        TimeSeriesQuery query = parse(configId, from, to, interval);
        return TimeSeriesResponse.of(query, repository.countPerBucket(query));
    }

    /** Turns the raw parameters into a {@link TimeSeriesQuery}, or throws with one error per bad parameter. */
    static TimeSeriesQuery parse(String configId, String from, String to, String interval) {
        QueryParameters params = new QueryParameters();
        Long config = params.configId(configId);
        Instant start = params.timestamp("from", from, true);
        Instant end = params.timestamp("to", to, true);
        params.checkRange(start, end);
        Interval size = params.oneOf("interval", interval, Interval.class, Interval::label, true);
        // Stop here if anything is wrong: the number of buckets only means something once the range and the interval are
        // both valid (and bucketCount would fail on a null).
        params.throwIfInvalid();

        params.check(TimeSeriesQuery.bucketCount(start, end, size) <= TimeSeriesQuery.MAX_BUCKETS,
                "interval", TOO_MANY_BUCKETS);
        params.throwIfInvalid();
        return new TimeSeriesQuery(config, start, end, size);
    }
}
