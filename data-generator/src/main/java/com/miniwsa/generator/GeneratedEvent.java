package com.miniwsa.generator;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Severity;

import java.time.Instant;

/**
 * One event as a client sends it to {@code POST /v1/events/ingest}: the assignment's JSON shape, field for field.
 *
 * <p>It is the generator's own record, not the ingest API's request DTO or the domain {@code SecurityEvent}: a client
 * depends on the JSON contract, not on the server's classes. There is no {@code receivedAt}, which only the server
 * sets. Enums and an {@code Instant} make a bad value impossible to build; Jackson writes them as their exact names
 * and as ISO-8601 text. Empty optional fields are left out.
 */
// Integer and Long (not int and long) for the optional numbers, because they can be null.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record GeneratedEvent(String eventId, Instant timestamp, long configId, String policyId, String clientIp,
                             String hostname, String path, String method, Integer statusCode, String userAgent,
                             Rule rule, Action action, GeoLocation geoLocation, Long requestSize, Long responseSize) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Rule(String id, String name, String message, Severity severity, Category category) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GeoLocation(String country, String city) {
    }
}
