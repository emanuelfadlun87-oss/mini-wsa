package com.miniwsa.api.ingest.publish;

import com.miniwsa.domain.SecurityEvent;

import java.util.List;

/**
 * Sends accepted events downstream for processing.
 *
 * <p>An interface so the ingest logic doesn't depend on Kafka, and tests can replace it with a mock.
 */
public interface EventPublisher {

    /**
     * Returns only once every event has been accepted downstream.
     *
     * @throws EventPublishException if that isn't possible
     */
    void publish(List<SecurityEvent> events);
}
