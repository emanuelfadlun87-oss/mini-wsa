package com.miniwsa.generator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.List;

/** Turns generated events into the JSON the ingest API accepts. */
public final class Json {

    /**
     * Times as ISO-8601 text ({@code "2026-05-20T14:32:10Z"}): Jackson's default is a number, which the API rejects.
     * Thread-safe once configured.
     */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private Json() {
    }

    /** A batch as one JSON array: the body of one ingest request. */
    public static String array(List<GeneratedEvent> events) {
        try {
            return MAPPER.writeValueAsString(events);
        } catch (JsonProcessingException e) {
            // Can't happen with our own simple records; if it does, it's a bug, not something the user can fix.
            throw new IllegalStateException("could not write events as JSON", e);
        }
    }
}
