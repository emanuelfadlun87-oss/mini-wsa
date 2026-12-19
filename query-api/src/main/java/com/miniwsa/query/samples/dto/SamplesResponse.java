package com.miniwsa.query.samples.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import com.miniwsa.query.samples.SamplesPage;
import com.miniwsa.query.samples.SamplesQuery;

import java.time.Instant;
import java.util.List;

/**
 * The JSON of {@code GET /v1/events/samples}: one page of events, newest first, with the {@code total} that match
 * (for paging) and the {@code limit} and {@code offset} used, so a client can compute the next page.
 *
 * <p>Separate from the domain record on purpose: we can rename or add a field inside the code without changing the JSON
 * that clients depend on.
 */
public record SamplesResponse(long total, int limit, int offset, List<SampleEvent> events) {

    /**
     * One enriched event, in the same nested shape as the JSON sent to {@code POST /v1/events/ingest} (so a client
     * can read it with the model it sends events with), plus what the pipeline added: {@code receivedAt},
     * {@code attackType} and {@code threatScore}. Optional fields that are empty are left out, as in the input.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SampleEvent(String eventId, Instant timestamp, Instant receivedAt, long configId, String policyId,
                              String clientIp, String hostname, String path, String method, Integer statusCode,
                              String userAgent, SampleRule rule, Action action, SampleGeoLocation geoLocation,
                              Long requestSize, Long responseSize, String attackType, int threatScore) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SampleRule(String id, String name, String message, Severity severity, Category category) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SampleGeoLocation(String country, String city) {
    }

    public static SamplesResponse of(SamplesQuery query, SamplesPage page) {
        return new SamplesResponse(page.total(), query.limit(), query.offset(),
                page.events().stream().map(SamplesResponse::toJson).toList());
    }

    private static SampleEvent toJson(EnrichedEvent enriched) {
        SecurityEvent e = enriched.event();
        GeoLocation geo = e.geoLocation();
        return new SampleEvent(e.eventId(), e.timestamp(), e.receivedAt(), e.configId(), e.policyId(), e.clientIp(),
                e.hostname(), e.path(), e.method(), e.statusCode(), e.userAgent(),
                new SampleRule(e.rule().id(), e.rule().name(), e.rule().message(), e.rule().severity(),
                        e.rule().category()),
                e.action(),
                geo == null ? null : new SampleGeoLocation(geo.country(), geo.city()),
                e.requestSize(), e.responseSize(), enriched.attackType(), enriched.threatScore());
    }
}
