package com.miniwsa.ingest.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.miniwsa.common.error.ValidationError;

import java.time.Instant;
import java.util.List;

/**
 * The 201 body: which events were accepted and when.
 *
 * <p>No threat score: scoring happens downstream, after this response is sent.
 *
 * @param accepted how many events were accepted
 * @param events   the accepted events, in request order
 * @param errors   the rejected events' errors; only present under the PARTIAL batch policy
 */
public record IngestResponse(
        int accepted,
        List<AcceptedEvent> events,
        // NON_EMPTY: without errors, the JSON has no "errors" field at all.
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ValidationError> errors) {

    /** One accepted event: its id, and when the server received it. */
    public record AcceptedEvent(String eventId, Instant receivedAt) {
    }
}
