package com.miniwsa.api.ingest.publish;

import com.miniwsa.domain.SecurityEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Temporary publisher that only logs. The Kafka publisher replaces it in the next step.
 */
@Component
class LoggingEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(LoggingEventPublisher.class);

    @Override
    public void publish(List<SecurityEvent> events) {
        log.info("Accepted {} events (not sent anywhere yet)", events.size());
    }
}
