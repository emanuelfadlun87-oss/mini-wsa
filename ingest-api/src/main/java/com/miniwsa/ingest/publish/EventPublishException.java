package com.miniwsa.ingest.publish;

/**
 * Events could not be handed over downstream (e.g. Kafka is down or too slow).
 *
 * <p>The exception handler answers 503 with Retry-After.
 *
 * <p>Some events of the batch may already have been stored. A client retry is still safe:
 * duplicates are removed downstream by eventId.
 */
public class EventPublishException extends RuntimeException {

    public EventPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
