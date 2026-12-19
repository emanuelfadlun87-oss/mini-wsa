package com.miniwsa.query.stats;

import com.miniwsa.query.stats.dto.StatsSummaryResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/stats/summary?configId=&from=&to=}: aggregated statistics for one configuration (or all of them)
 * over {@code [from, to)}.
 *
 * <p>The parameters are taken as optional strings and checked by {@link StatsService}, so a missing or malformed
 * one gets our error format instead of Spring's.
 */
@RestController
public class StatsController {

    private final StatsService statsService;

    public StatsController(StatsService statsService) {
        this.statsService = statsService;
    }

    // Only HTTP here. Errors are thrown as exceptions, and QueryExceptionHandler turns them into 400 or 503.
    @GetMapping("/v1/stats/summary")
    public StatsSummaryResponse summary(@RequestParam(required = false) String configId,
                                        @RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to) {
        return statsService.summary(configId, from, to);
    }
}
