package com.miniwsa.query.timeseries;

import com.miniwsa.query.timeseries.dto.TimeSeriesResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/stats/timeseries?configId=&from=&to=&interval=}: event counts per 1 minute, 5 minutes or 1 hour over
 * {@code [from, to)}, for a line chart.
 *
 * <p>The parameters are taken as optional strings and checked by {@link TimeSeriesService}, so a missing or malformed
 * one gets our error format instead of Spring's.
 */
@RestController
public class TimeSeriesController {

    private final TimeSeriesService timeSeriesService;

    public TimeSeriesController(TimeSeriesService timeSeriesService) {
        this.timeSeriesService = timeSeriesService;
    }

    // Only HTTP here. Errors are thrown as exceptions, and QueryExceptionHandler turns them into 400 or 503.
    @GetMapping("/v1/stats/timeseries")
    public TimeSeriesResponse timeSeries(@RequestParam(required = false) String configId,
                                         @RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @RequestParam(required = false) String interval) {
        return timeSeriesService.timeSeries(configId, from, to, interval);
    }
}
