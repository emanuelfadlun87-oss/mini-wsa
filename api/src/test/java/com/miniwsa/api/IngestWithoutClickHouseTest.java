package com.miniwsa.api;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The API depends on ClickHouse only for the stats and samples APIs: with ClickHouse unreachable it must still
 * start, accept events and count as alive. ClickHouse points at a port where nothing listens; Kafka is real.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:clickhouse://localhost:1/mini_wsa",
        "logging.level.org.apache.kafka=WARN"})
class IngestWithoutClickHouseTest {

    @Container
    @ServiceConnection
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:3.8.0");

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void startsAndIngestsWhileClickHouseIsDown() {
        String event = """
                {"eventId":"no-clickhouse-1","timestamp":"%s","configId":1,"clientIp":"203.0.113.42",
                 "hostname":"www.example.com","path":"/","method":"GET",
                 "rule":{"id":"1","severity":"LOW","category":"BOT"},"action":"MONITOR"}
                """.formatted(Instant.now());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> response = http.postForEntity("/v1/events/ingest", new HttpEntity<>(event, headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(jdbcTemplate).as("the JdbcTemplate exists, it just can't connect yet").isNotNull();
    }

    @Test
    void livenessIsUpButFullHealthShowsClickHouseDown() {
        ResponseEntity<JsonNode> liveness = http.getForEntity("/actuator/health/liveness", JsonNode.class);
        ResponseEntity<JsonNode> health = http.getForEntity("/actuator/health", JsonNode.class);

        // Docker compose checks liveness: the API stays "healthy" and keeps receiving events.
        assertThat(liveness.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(liveness.getBody().path("status").asText()).isEqualTo("UP");
        // The full health shows what's wrong.
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(health.getBody().path("components").path("db").path("status").asText()).isEqualTo("DOWN");
    }
}
