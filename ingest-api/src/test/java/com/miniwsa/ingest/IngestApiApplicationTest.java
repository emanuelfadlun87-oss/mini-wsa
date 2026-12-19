package com.miniwsa.ingest;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Starts the whole Spring context once, to catch wiring mistakes (a missing bean, bad config)
 * that unit tests with hand-built objects can't see.
 *
 * <p>No Kafka is needed: the producer only connects on the first send, and creating the topic
 * at startup is turned off here (the Kafka integration test covers it).
 */
@SpringBootTest(properties = "spring.kafka.admin.auto-create=false")
class IngestApiApplicationTest {

    // Empty on purpose: if Spring can't start the app, the test fails before it gets here.
    @Test
    void contextLoads() {
    }
}
