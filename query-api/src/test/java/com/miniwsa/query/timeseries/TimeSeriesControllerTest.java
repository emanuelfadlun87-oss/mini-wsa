package com.miniwsa.query.timeseries;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests the HTTP layer of the time-series API with the real service and error handler, but no ClickHouse: the
 * repository is a mock. The SQL itself is tested in {@link TimeSeriesRepositoryTest}.
 */
@WebMvcTest(TimeSeriesController.class)
@Import(TimeSeriesService.class)
class TimeSeriesControllerTest {

    private static final String URL = "/v1/stats/timeseries";
    private static final Instant FROM = Instant.parse("2026-05-20T14:00:00Z");

    @Autowired
    MockMvc mvc;

    // A fake that Mockito makes: each test decides what it returns.
    @MockitoBean
    TimeSeriesRepository repository;

    /** Strict comparison (the last {@code true}): an extra or missing field fails the test. */
    @Test
    void returnsOnePointPerBucketEmptyOnesIncluded() throws Exception {
        when(repository.countPerBucket(any())).thenReturn(List.of(
                new Bucket(FROM, 120), new Bucket(FROM.plusSeconds(300), 0)));

        mvc.perform(get(URL).param("configId", "14227").param("from", "2026-05-20T16:00:00+02:00")
                        .param("to", "2026-05-20T14:10:00Z").param("interval", "5m"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {
                          "configId": 14227,
                          "timeRange": { "from": "2026-05-20T14:00:00Z", "to": "2026-05-20T14:10:00Z" },
                          "interval": "5m",
                          "buckets": [
                            { "timestamp": "2026-05-20T14:00:00Z", "count": 120 },
                            { "timestamp": "2026-05-20T14:05:00Z", "count": 0 }
                          ]
                        }
                        """, true));

        verify(repository).countPerBucket(
                new TimeSeriesQuery(14227L, FROM, FROM.plusSeconds(600), Interval.FIVE_MINUTES));
    }

    /** configId is null in the response, not missing. The mock returns an empty list when it isn't told otherwise. */
    @Test
    void withoutConfigIdCoversAllConfigurations() throws Exception {
        mvc.perform(get(URL).param("from", "2026-05-20T14:00:00Z").param("to", "2026-05-20T15:00:00Z")
                        .param("interval", "1h"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"configId\":null")));

        verify(repository).countPerBucket(
                new TimeSeriesQuery(null, FROM, FROM.plusSeconds(3_600), Interval.ONE_HOUR));
    }

    @Test
    void fromToAndIntervalAreRequired() throws Exception {
        mvc.perform(get(URL))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", contains("from", "to", "interval")))
                .andExpect(jsonPath("$.errors[*].message", contains("is required", "is required", "is required")));
    }

    /** Three mistakes, three errors, and ClickHouse isn't asked. */
    @Test
    void reportsEveryBadParameterAtOnce() throws Exception {
        mvc.perform(get(URL).param("configId", "0").param("from", "2026-05-20T15:00:00Z")
                        .param("to", "2026-05-20T14:00:00Z").param("interval", "10m"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", contains("configId", "to", "interval")))
                .andExpect(jsonPath("$.errors[1].message").value("must be after from"))
                .andExpect(jsonPath("$.errors[2].message").value("must be one of 1m, 5m, 1h"));

        verify(repository, never()).countPerBucket(any());
    }

    /** A year in minutes is over 500,000 points, so the client is told what to change. */
    @Test
    void rejectsARangeWithTooManyBucketsForTheInterval() throws Exception {
        mvc.perform(get(URL).param("from", "2026-01-01T00:00:00Z").param("to", "2027-01-01T00:00:00Z")
                        .param("interval", "1m"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("interval"))
                .andExpect(jsonPath("$.errors[0].message").value(
                        "gives more than 1,500 points for this range; use a larger interval or a shorter range"));

        verify(repository, never()).countPerBucket(any());
    }

    @Test
    void answers503WhenClickHouseIsUnreachable() throws Exception {
        when(repository.countPerBucket(any())).thenThrow(new CannotGetJdbcConnectionException("no connection"));

        mvc.perform(get(URL).param("from", "2026-05-20T14:00:00Z").param("to", "2026-05-20T15:00:00Z")
                        .param("interval", "1m"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"));
    }
}
