package com.miniwsa.query.samples;

import com.miniwsa.domain.enrichment.EnrichedEvent;

import java.util.List;

/**
 * One page of events, newest first.
 *
 * @param total  how many events match the filters in all, for paging
 * @param events this page's events
 */
public record SamplesPage(long total, List<EnrichedEvent> events) {

    /** Keeps its own copy of the list, so the page can't change after it's created. */
    public SamplesPage {
        events = List.copyOf(events);
    }
}
