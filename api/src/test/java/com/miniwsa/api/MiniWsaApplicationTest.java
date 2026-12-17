package com.miniwsa.api;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Starts the whole Spring context once, to catch wiring mistakes (a missing bean, bad config)
 * that unit tests with hand-built objects can't see.
 */
@SpringBootTest
class MiniWsaApplicationTest {

    @Test
    void contextLoads() {
    }
}
