package com.miniwsa.query.samples;

import com.miniwsa.query.samples.dto.SamplesResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/events/samples?configId=&from=&to=&category=&action=&limit=&offset=}: individual enriched events,
 * newest first, one page at a time. Every parameter is optional.
 *
 * <p>The path is under {@code /v1/events}, like ingestion, but this is the query API (the read side): in production a
 * gateway routes by method and path, {@code POST /v1/events/ingest} to the ingest API, the rest here.
 *
 * <p>The parameters are taken as optional strings and checked by {@link SamplesService}, so a bad one gets our error
 * format instead of Spring's.
 */
@RestController
public class SamplesController {

    private final SamplesService samplesService;

    public SamplesController(SamplesService samplesService) {
        this.samplesService = samplesService;
    }

    // Only HTTP here. Errors are thrown as exceptions, and QueryExceptionHandler turns them into 400 or 503.
    @GetMapping("/v1/events/samples")
    public SamplesResponse samples(@RequestParam(required = false) String configId,
                                   @RequestParam(required = false) String from,
                                   @RequestParam(required = false) String to,
                                   @RequestParam(required = false) String category,
                                   @RequestParam(required = false) String action,
                                   @RequestParam(required = false) String limit,
                                   @RequestParam(required = false) String offset) {
        return samplesService.samples(configId, from, to, category, action, limit, offset);
    }
}
