package com.miniwsa.ingest.publish;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit test with a mocked KafkaTemplate: checks what we send and how we react to Kafka's answers.
 * Sending to a real Kafka is covered by the integration test.
 */
class KafkaEventPublisherTest {

    private static final PublishProperties PROPERTIES =
            new PublishProperties("raw-events", 6, 1, Duration.ofMillis(200));

    /** Built like Spring Boot's ObjectMapper, so times are written as ISO-8601 strings. */
    private final ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json().build();

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);

    private KafkaEventPublisher publisher;

    /** A new publisher for each test, so no test sees what another one did. */
    @BeforeEach
    void setUp() {
        publisher = new KafkaEventPublisher(kafkaTemplate, objectMapper, PROPERTIES);
    }

    private static SecurityEvent event(String eventId, String clientIp) {
        return new SecurityEvent(eventId, Instant.parse("2026-05-20T14:32:10Z"), 14227L, null, clientIp,
                "www.example.com", "/login", "POST", 403, null,
                new Rule("950001", null, null, Severity.CRITICAL, Category.INJECTION), Action.DENY,
                null, null, null, Instant.parse("2026-05-20T14:32:11Z"));
    }

    /**
     * What send() returns when Kafka has stored the message. The publisher only checks that it succeeded, so null is
     * enough.
     */
    private static CompletableFuture<SendResult<String, String>> acknowledged() {
        return CompletableFuture.completedFuture(null);
    }

    @Test
    void sendsEachEventToTheTopicKeyedByClientIp() throws Exception {
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenReturn(acknowledged());

        publisher.publish(List.of(event("evt-1", "203.0.113.42"), event("evt-2", "2001:db8::1")));

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> value = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate, times(2)).send(eq("raw-events"), key.capture(), value.capture());
        assertThat(key.getAllValues()).containsExactly("203.0.113.42", "2001:db8::1");

        JsonNode json = objectMapper.readTree(value.getAllValues().getFirst());
        assertThat(json.get("eventId").asText()).isEqualTo("evt-1");
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-05-20T14:32:10Z");
        assertThat(json.get("receivedAt").asText()).isEqualTo("2026-05-20T14:32:11Z");
        assertThat(json.get("rule").get("severity").asText()).isEqualTo("CRITICAL");
    }

    /** The first event is stored and the second isn't: the whole call fails, and the client sends both again. */
    @Test
    void failsIfAnySendFails() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(acknowledged())
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker said no")));

        assertThatThrownBy(() -> publisher.publish(List.of(event("evt-1", "1.1.1.1"), event("evt-2", "2.2.2.2"))))
                .isInstanceOf(EventPublishException.class)
                .hasMessage("Kafka did not store all events")
                .hasRootCauseMessage("broker said no");
    }

    /** A future that never completes: the publisher gives up after its 200 ms timeout. */
    @Test
    void failsIfKafkaDoesNotAnswerInTime() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString())).thenReturn(new CompletableFuture<>());

        assertThatThrownBy(() -> publisher.publish(List.of(event("evt-1", "1.1.1.1"))))
                .isInstanceOf(EventPublishException.class)
                .hasMessageContaining("did not acknowledge");
    }

    /** send() itself can fail too, e.g. when there's no connection at all. */
    @Test
    void failsIfSendCannotReachKafka() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenThrow(new KafkaException("Send failed"));

        assertThatThrownBy(() -> publisher.publish(List.of(event("evt-1", "1.1.1.1"))))
                .isInstanceOf(EventPublishException.class)
                .hasMessage("could not send events to Kafka");
    }
}
