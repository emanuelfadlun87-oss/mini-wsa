package com.miniwsa.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of ingestion: the whole application on a real HTTP port, publishing to a real Kafka
 * that Testcontainers starts in Docker. Nothing is mocked.
 *
 * <p>{@code @ServiceConnection} points {@code spring.kafka.bootstrap-servers} at the container, so the
 * app is configured exactly as in production apart from the broker address.
 *
 * <p>The tests share one Kafka and one topic, so each test uses its own eventIds and only looks at
 * its own messages.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Kafka clients log their whole configuration at INFO; keep the test output readable.
        properties = "logging.level.org.apache.kafka=WARN")
class IngestKafkaIntegrationTest {

    /** The same image as docker-compose.yml, so the test runs against the Kafka we use. */
    @Container
    @ServiceConnection
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.8.0");

    private static final String TOPIC = "raw-events";

    // An HTTP client that already knows the app's random port.
    @Autowired
    TestRestTemplate rest;

    @Autowired
    ObjectMapper objectMapper;

    // --- the tests ---

    /** The main test: send a batch over HTTP, then read it back from Kafka with a normal consumer. */
    @Test
    void publishesAcceptedEventsToKafkaKeyedByClientIp() throws Exception {
        String run = UUID.randomUUID().toString();
        String ipA = "203.0.113.42";
        String ipB = "2001:db8::1";
        List<String> idsA = List.of(run + "-a1", run + "-a2", run + "-a3");
        String idB = run + "-b1";

        ResponseEntity<String> response = post(array(
                event(idsA.get(0), ipA), event(idsA.get(1), ipA), event(idB, ipB), event(idsA.get(2), ipA)));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.get("accepted").asInt()).isEqualTo(4);
        Instant receivedAt = Instant.parse(body.get("events").get(0).get("receivedAt").asText());

        List<ConsumerRecord<String, String>> records = readMessages(run, 4);
        assertThat(records).hasSize(4);

        // Key = clientIp, payload = the event with the server's receivedAt.
        for (ConsumerRecord<String, String> record : records) {
            JsonNode event = objectMapper.readTree(record.value());
            assertThat(record.key()).isEqualTo(event.get("clientIp").asText());
            assertThat(event.get("timestamp").asText()).isEqualTo("2026-05-20T14:32:10Z");
            assertThat(event.get("rule").get("category").asText()).isEqualTo("INJECTION");
            assertThat(Instant.parse(event.get("receivedAt").asText())).isEqualTo(receivedAt);
        }

        // All of one IP's events are in one partition, in the order they were sent.
        List<ConsumerRecord<String, String>> fromA = records.stream().filter(r -> r.key().equals(ipA)).toList();
        assertThat(fromA).extracting(ConsumerRecord::partition).containsOnly(fromA.getFirst().partition());
        assertThat(fromA).extracting(r -> eventId(r)).containsExactlyElementsOf(idsA);
    }

    /** The app creates the topic itself at startup: asks Kafka what it looks like. */
    @Test
    void createsTheTopicWithSixPartitions() throws Exception {
        try (AdminClient admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
            var description = admin.describeTopics(List.of(TOPIC)).allTopicNames().get().get(TOPIC);
            assertThat(description.partitions()).hasSize(6);
        }
    }

    @Test
    void invalidBatchIsRejectedAndNothingIsPublished() {
        String run = UUID.randomUUID().toString();
        long before = messageCount();

        ResponseEntity<String> response = post(array(
                event(run + "-ok", "203.0.113.42"),
                event(run + "-bad", "not-an-ip")));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"field\":\"clientIp\"");
        assertThat(messageCount()).isEqualTo(before);
    }

    /** One event over the limit of 1,000. */
    @Test
    void tooLargeBatchIsRejectedWith413AndNothingIsPublished() {
        long before = messageCount();

        ResponseEntity<String> response =
                post(array(Collections.nCopies(1001, event("evt-big", "203.0.113.42")).toArray(String[]::new)));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(messageCount()).isEqualTo(before);
    }

    /**
     * The length limits exist so that Kafka (at most 1 MB per message) never refuses an event we accepted: that gave a
     * 503 "please retry" that could never work. Here every text is as long as allowed, with a character that takes 6
     * bytes in JSON, the worst case (after one letter: only control characters would count as blank).
     */
    @Test
    void theLargestAllowedEventFitsInAKafkaMessage() {
        String shortText = "x" + "\\u0001".repeat(255);
        String longText = "x" + "\\u0001".repeat(8_191);

        ResponseEntity<String> response = post("""
                {
                  "eventId": "%1$s", "timestamp": "2026-05-20T14:32:10Z", "configId": 14227, "policyId": "%1$s",
                  "clientIp": "203.0.113.42", "hostname": "%1$s", "path": "%2$s", "method": "%1$s",
                  "userAgent": "%2$s", "action": "DENY", "geoLocation": { "country": "%1$s", "city": "%1$s" },
                  "rule": { "id": "%1$s", "name": "%1$s", "message": "%2$s", "severity": "LOW", "category": "BOT" }
                }
                """.formatted(shortText, longText));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    /** A user agent of 2 MB: a clear 400 instead of the 503 that could never succeed. */
    @Test
    void anEventTooLargeForKafkaIsRejectedWith400() {
        String event = event("evt-huge", "203.0.113.42")
                .replace("\"action\"", "\"userAgent\": \"" + "x".repeat(2_000_000) + "\", \"action\"");

        ResponseEntity<String> response = post(event);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("\"field\":\"userAgent\"", "must be at most 8192 characters");
    }

    // --- helpers ---

    /** A real HTTP request to the running app. */
    private ResponseEntity<String> post(String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.postForEntity("/v1/events/ingest", new HttpEntity<>(json, headers), String.class);
    }

    /** Only the required fields, with a +02:00 timestamp, so the test also sees the conversion to UTC. */
    private static String event(String eventId, String clientIp) {
        return """
                {
                  "eventId": "%s",
                  "timestamp": "2026-05-20T16:32:10+02:00",
                  "configId": 14227,
                  "clientIp": "%s",
                  "hostname": "www.example.com",
                  "path": "/api/v1/login",
                  "method": "POST",
                  "rule": { "id": "950001", "severity": "CRITICAL", "category": "INJECTION" },
                  "action": "DENY"
                }
                """.formatted(eventId, clientIp);
    }

    private static String array(String... events) {
        return "[" + String.join(",", events) + "]";
    }

    private String eventId(ConsumerRecord<String, String> record) {
        try {
            return objectMapper.readTree(record.value()).get("eventId").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** No consumer group and no commits: each call reads what it wants, without affecting the other tests. */
    private static KafkaConsumer<String, String> consumer() {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false));
    }

    private static List<TopicPartition> partitions(KafkaConsumer<String, String> consumer) {
        return consumer.partitionsFor(TOPIC).stream()
                .map(p -> new TopicPartition(TOPIC, p.partition()))
                .toList();
    }

    /**
     * Reads the topic from the start and returns this test's messages (eventIds starting with {@code run}),
     * in topic order within each partition. Waits up to 10 s for {@code expected} of them.
     */
    private List<ConsumerRecord<String, String>> readMessages(String run, int expected) {
        try (KafkaConsumer<String, String> consumer = consumer()) {
            consumer.assign(partitions(consumer));
            // assign and not subscribe: we read every partition ourselves, from the first message.
            consumer.seekToBeginning(consumer.assignment());
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (found.size() < expected && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.value().contains("\"eventId\":\"" + run)) {
                        found.add(record);
                    }
                }
            }
            return found;
        }
    }

    /** Total number of messages ever written to the topic (sum of the partitions' end offsets). */
    private static long messageCount() {
        try (KafkaConsumer<String, String> consumer = consumer()) {
            Set<TopicPartition> all = partitions(consumer).stream().collect(Collectors.toSet());
            return consumer.endOffsets(all).values().stream().mapToLong(Long::longValue).sum();
        }
    }
}
