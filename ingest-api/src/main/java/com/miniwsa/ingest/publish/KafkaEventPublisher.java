package com.miniwsa.ingest.publish;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.miniwsa.domain.SecurityEvent;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes events to Kafka, one message per event.
 *
 * <ul>
 *   <li><b>Key = clientIp.</b> Kafka sends equal keys to the same partition, so each IP's events stay
 *       in order, and different IPs spread over the partitions.</li>
 *   <li><b>Value = the event as JSON</b>, with times as ISO-8601 strings in UTC. This format is a
 *       contract with the stream processor, so it's set here explicitly instead of depending on the
 *       app-wide {@code spring.jackson.*} settings.</li>
 *   <li><b>Waits for every acknowledgement.</b> All sends start at once (the producer batches them),
 *       then we wait for all of them, so the API's 201 means the whole batch is stored in Kafka.</li>
 * </ul>
 *
 * <p>A batch isn't atomic: if one send fails, others may already be stored. The client gets a 503 and
 * retries the batch; the duplicates that creates are removed downstream by eventId.
 */
@Component
public class KafkaEventPublisher implements EventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final PublishProperties properties;

    public KafkaEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper objectMapper,
                               PublishProperties properties) {
        this.kafkaTemplate = kafkaTemplate;
        // A copy, so changing the message format can't affect the API's JSON, and vice versa.
        this.objectMapper = objectMapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.properties = properties;
    }

    @Override
    public void publish(List<SecurityEvent> events) {
        try {
            // Start all the sends without waiting in between. send(topic, key, value) returns a future: "I'll tell you when
            // Kafka has it". Waiting for each one before sending the next would be far slower.
            CompletableFuture<?>[] sends = events.stream()
                    .map(event -> kafkaTemplate.send(properties.topic(), event.clientIp(), toJson(event)))
                    .toArray(CompletableFuture[]::new);

            // Now wait once, for all of them together. If any of them failed, get() throws.
            CompletableFuture.allOf(sends).get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (org.springframework.kafka.KafkaException | org.apache.kafka.common.KafkaException e) {
            // send() itself failed, e.g. it couldn't reach Kafka within max.block.ms.
            // (Spring and the Kafka client each have their own KafkaException.)
            throw new EventPublishException("could not send events to Kafka", e);
        } catch (ExecutionException e) {
            // Kafka rejected or timed out at least one message.
            throw new EventPublishException("Kafka did not store all events", e.getCause());
        } catch (TimeoutException e) {
            throw new EventPublishException(
                    "Kafka did not acknowledge the events within " + properties.sendTimeout(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // keep the interrupt visible to the caller
            throw new EventPublishException("interrupted while waiting for Kafka", e);
        }
    }

    private String toJson(SecurityEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            // Can't happen for our records; if it does, it's a bug, not a Kafka problem.
            throw new IllegalStateException("could not serialize event " + event.eventId(), e);
        }
    }
}
