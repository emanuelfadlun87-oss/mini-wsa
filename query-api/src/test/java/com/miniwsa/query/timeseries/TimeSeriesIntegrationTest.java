package com.miniwsa.query.timeseries;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.miniwsa.query.ClickHouseTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of the time-series API: the whole query app on a real HTTP port, reading a real ClickHouse that
 * Testcontainers starts with the same image and init script as docker compose. Nothing is mocked.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TimeSeriesIntegrationTest {

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    /** Points the app's datasource at the container (its port is only known once it has started). */
    @DynamicPropertySource
    static void clickHouseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> ClickHouseTestSupport.jdbcUrl(clickHouse));
    }

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    // An HTTP client that already knows the app's random port.
    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    /** Compares the whole JSON. The quiet five minutes in the middle are there with a count of 0. */
    @Test
    void returnsTheWholeSeriesForOneConfiguration() throws Exception {
        insert("a", 14227, 60);
        insert("b", 14227, 240);
        insert("b", 14227, 240);       // a duplicate: counted once
        insert("c", 14227, 660);
        insert("other-config", 999, 60);
        insert("before", 14227, -1);
        insert("at-to", 14227, 900);

        ResponseEntity<JsonNode> response =
                get("/v1/stats/timeseries?configId=14227&from=2026-05-20T14:00:00Z&to=2026-05-20T14:15:00Z&interval=5m");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(json.readTree("""
                {
                  "configId": 14227,
                  "timeRange": { "from": "2026-05-20T14:00:00Z", "to": "2026-05-20T14:15:00Z" },
                  "interval": "5m",
                  "buckets": [
                    { "timestamp": "2026-05-20T14:00:00Z", "count": 2 },
                    { "timestamp": "2026-05-20T14:05:00Z", "count": 0 },
                    { "timestamp": "2026-05-20T14:10:00Z", "count": 1 }
                  ]
                }
                """));
    }

    /** A +05:30 offset: the range is converted, but hourly buckets still start on the UTC hour. */
    @Test
    void bucketsFollowTheUtcClockWhateverTheRequestsOffset() {
        insert("inside", 1, 1_800);

        // 19:30+05:30 is 14:00Z; the '+' must be URL-encoded, or it arrives as a space
        JsonNode buckets = get("/v1/stats/timeseries?from=2026-05-20T19:45:00%2B05:30&to=2026-05-20T21:00:00%2B05:30"
                + "&interval=1h").getBody().path("buckets");

        assertThat(buckets).hasSize(2);
        assertThat(buckets.path(0).path("timestamp").asText()).isEqualTo("2026-05-20T14:00:00Z");
        assertThat(buckets.path(0).path("count").asLong()).isEqualTo(1);
        assertThat(buckets.path(1).path("timestamp").asText()).isEqualTo("2026-05-20T15:00:00Z");
        assertThat(buckets.path(1).path("count").asLong()).isZero();
    }

    /** Two endpoints, one truth: the points of the chart add up to the total of the summary. */
    @Test
    void addsUpToTheSummaryOfTheSameRange() {
        for (int i = 0; i < 30; i++) {
            insert("e" + i, 1 + i % 3, i * 47);
        }
        String range = "from=2026-05-20T14:02:30Z&to=2026-05-20T14:19:10Z";

        long total = get("/v1/stats/summary?" + range).getBody().path("totalEvents").asLong();
        long sum = 0;
        for (JsonNode bucket : get("/v1/stats/timeseries?" + range + "&interval=1m").getBody().path("buckets")) {
            sum += bucket.path("count").asLong();
        }

        assertThat(total).isBetween(1L, 29L); // the range cuts some events off
        assertThat(sum).isEqualTo(total);
    }

    @Test
    void invalidParametersGet400() {
        ResponseEntity<JsonNode> response = get("/v1/stats/timeseries?from=2026-05-20T14:00:00Z&interval=2m");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode errors = response.getBody().path("errors");
        assertThat(errors).hasSize(2);
        assertThat(errors.path(0).path("field").asText()).isEqualTo("to");
        assertThat(errors.path(1).path("message").asText()).isEqualTo("must be one of 1m, 5m, 1h");
    }

    /** Takes a ready URI, so what the test encoded (such as %2B) isn't encoded a second time. */
    private ResponseEntity<JsonNode> get(String pathAndQuery) {
        return http.getForEntity(URI.create(http.getRootUri() + pathAndQuery), JsonNode.class);
    }

    /** An event {@code seconds} after {@link #T0}. */
    private void insert(String eventId, long configId, int seconds) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, T0.plusSeconds(seconds), "203.0.113.1", "/",
                "BOT", "MONITOR", 10);
    }
}
