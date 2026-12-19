package com.miniwsa.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A security event (DLR, Data Log Record) as accepted by the ingest API.
 *
 * <p>Immutable: an event is a fact that already happened. Required fields are checked here,
 * so an invalid event can't exist anywhere in the system. The API validates requests first
 * to give clients a clear error per field; these checks are the last line of defence.
 *
 * <p>Optional numbers use boxed types ({@code Integer}, {@code Long}), so "not sent" is
 * {@code null} and never confused with {@code 0}.
 *
 * <p>Enrichment ({@code attackType}, {@code threatScore}) happens downstream and is not part of this type.
 *
 * @param eventId      unique id, used for dedup downstream (required)
 * @param timestamp    when the event happened at the edge, in UTC (required)
 * @param configId     security configuration id (required)
 * @param policyId     security policy id (optional)
 * @param clientIp     IPv4 or IPv6 address of the client (required)
 * @param hostname     requested host (required)
 * @param path         requested path (required)
 * @param method       HTTP method, kept as a string since malformed requests may carry any value (required)
 * @param statusCode   HTTP status returned (optional)
 * @param userAgent    client user agent (optional)
 * @param rule         the rule that fired (required)
 * @param action       what the edge did (required)
 * @param geoLocation  where the client is (optional)
 * @param requestSize  request size in bytes (optional)
 * @param responseSize response size in bytes (optional)
 * @param receivedAt   when the ingest API received the event, in UTC (required, set by the server)
 */
public record SecurityEvent(
        String eventId,
        Instant timestamp,
        long configId,
        String policyId,
        String clientIp,
        String hostname,
        String path,
        String method,
        Integer statusCode,
        String userAgent,
        Rule rule,
        Action action,
        GeoLocation geoLocation,
        Long requestSize,
        Long responseSize,
        Instant receivedAt) {

    // configId isn't checked: it's a primitive long, so it can't be null. The optional fields may be null.
    public SecurityEvent {
        Objects.requireNonNull(eventId, "eventId is required");
        Objects.requireNonNull(timestamp, "timestamp is required");
        Objects.requireNonNull(clientIp, "clientIp is required");
        Objects.requireNonNull(hostname, "hostname is required");
        Objects.requireNonNull(path, "path is required");
        Objects.requireNonNull(method, "method is required");
        Objects.requireNonNull(rule, "rule is required");
        Objects.requireNonNull(action, "action is required");
        Objects.requireNonNull(receivedAt, "receivedAt is required");
    }
}
