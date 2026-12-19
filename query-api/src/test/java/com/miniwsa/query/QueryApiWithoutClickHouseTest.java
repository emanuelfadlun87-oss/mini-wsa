package com.miniwsa.query;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole query API on a real port, with ClickHouse unreachable (a port where nothing listens): it must still
 * start, count as alive, and answer 503 with Retry-After, so clients know to come back.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.url=jdbc:clickhouse://localhost:1/mini_wsa")
class QueryApiWithoutClickHouseTest {

    @Autowired
    private TestRestTemplate http;

    /** The app starts even when ClickHouse is down, and recovers by itself when ClickHouse is back. */
    @Test
    void startsAndAnswers503() {
        ResponseEntity<JsonNode> response = http.getForEntity(
                "/v1/stats/summary?from=2026-05-20T14:00:00Z&to=2026-05-20T15:00:00Z", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        assertThat(response.getBody().path("errors").path(0).path("message").asText())
                .isEqualTo("data is unavailable right now, please retry");
    }

    @Test
    void livenessIsUpButFullHealthShowsClickHouseDown() {
        ResponseEntity<JsonNode> liveness = http.getForEntity("/actuator/health/liveness", JsonNode.class);
        ResponseEntity<JsonNode> health = http.getForEntity("/actuator/health", JsonNode.class);

        // Docker compose checks liveness: restarting the API wouldn't bring ClickHouse back.
        assertThat(liveness.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(liveness.getBody().path("status").asText()).isEqualTo("UP");
        // The full health shows what's wrong.
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(health.getBody().path("components").path("db").path("status").asText()).isEqualTo("DOWN");
    }
}
