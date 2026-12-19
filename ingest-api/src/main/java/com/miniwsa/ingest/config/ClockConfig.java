package com.miniwsa.ingest.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Provides the clock used for server-side timestamps such as {@code receivedAt}.
 *
 * <p>Code asks for a {@link Clock} instead of calling {@code Instant.now()}, so tests can pass
 * a fixed clock and get predictable times.
 */
@Configuration
public class ClockConfig {

    /** The real clock, in UTC like every time in the system. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
