package com.miniwsa.query.stats;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of the stats API: the whole query app on a real HTTP port, reading a real ClickHouse that
 * Testcontainers starts with the same image and init script as docker compose. Nothing is mocked: request
 * parameters, the service, the SQL, the connection pool and the JSON all run as in production.
 *
 * <p>Rows are inserted the way the stream processor stores them (one INSERT per call, merges stopped), so a
 * duplicate really is two rows and the endpoint must count it once.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StatsIntegrationTest {

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    /** Points the app's datasource at the container (its port is only known once it has started). */
    @DynamicPropertySource
    static void clickHouseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> ClickHouseTestSupport.jdbcUrl(clickHouse));
    }

    private static final Instant FROM = Instant.parse("2026-05-20T14:00:00Z");
    private static final Instant TO = Instant.parse("2026-05-20T15:00:00Z");

    // An HTTP client that already knows the app's random port.
    @Autowired
    private TestRestTemplate http;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    /** The main test: every part of the response, with a duplicate and events that must not count. */
    @Test
    void summarizesOneConfigurationOverHttp() {
        // config 14227: 3 injections from one IP (one of them stored twice), 1 bot, 1 XSS
        insert("e1", 14227, 1, "203.0.113.42", "/api/v1/login", "INJECTION", "DENY", 75);
        insert("e1", 14227, 1, "203.0.113.42", "/api/v1/login", "INJECTION", "DENY", 75); // a retry, same event
        insert("e2", 14227, 2, "203.0.113.42", "/api/v1/login", "INJECTION", "DENY", 75);
        insert("e3", 14227, 3, "203.0.113.42", "/search", "INJECTION", "ALERT", 50);
        insert("e4", 14227, 4, "198.51.100.7", "/search", "BOT", "MONITOR", 10);
        insert("e5", 14227, 5, "192.0.2.9", "/admin", "XSS", "ALERT", 55);
        // noise the summary must leave out: another configuration, and the same configuration outside the range
        insert("other-config", 999, 6, "203.0.113.42", "/api/v1/login", "INJECTION", "DENY", 75);
        insertAt("at-to", 14227, TO, "203.0.113.42", "/api/v1/login", "INJECTION", "DENY", 75);

        ResponseEntity<JsonNode> response = summary("configId=14227&from=" + FROM + "&to=" + TO);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.path("configId").asLong()).isEqualTo(14227);
        assertThat(body.path("timeRange").path("from").asText()).isEqualTo("2026-05-20T14:00:00Z");
        assertThat(body.path("timeRange").path("to").asText()).isEqualTo("2026-05-20T15:00:00Z");
        assertThat(body.path("totalEvents").asLong()).isEqualTo(5);

        assertThat(fieldNames(body.path("byCategory"))).containsExactly("INJECTION", "BOT", "XSS");
        assertThat(body.path("byCategory").path("INJECTION").path("count").asLong()).isEqualTo(3);
        assertThat(body.path("byCategory").path("INJECTION").path("avgThreatScore").asDouble()).isEqualTo(66.7);
        assertThat(body.path("byCategory").path("BOT").path("avgThreatScore").asDouble()).isEqualTo(10.0);

        assertThat(fieldNames(body.path("byAction"))).containsExactly("ALERT", "DENY", "MONITOR");
        assertThat(body.path("byAction").path("DENY").asLong()).isEqualTo(2);

        JsonNode attackers = body.path("topAttackers");
        assertThat(attackers).hasSize(3);
        assertThat(attackers.path(0).path("clientIp").asText()).isEqualTo("203.0.113.42");
        assertThat(attackers.path(0).path("count").asLong()).isEqualTo(3);
        assertThat(attackers.path(0).path("avgThreatScore").asDouble()).isEqualTo(66.7);
        // a tie (1 event each), so ordered by IP
        assertThat(attackers.path(1).path("clientIp").asText()).isEqualTo("192.0.2.9");
        assertThat(attackers.path(2).path("clientIp").asText()).isEqualTo("198.51.100.7");

        JsonNode paths = body.path("topTargetedPaths");
        assertThat(paths.path(0).path("path").asText()).isEqualTo("/api/v1/login");
        assertThat(paths.path(0).path("count").asLong()).isEqualTo(2);
        assertThat(paths.path(1).path("path").asText()).isEqualTo("/search");
        assertThat(paths.path(1).path("count").asLong()).isEqualTo(2);
        assertThat(paths.path(2).path("path").asText()).isEqualTo("/admin");
    }

    @Test
    void withoutConfigIdAggregatesEveryConfiguration() {
        insert("a", 1, 1, "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("b", 2, 2, "203.0.113.2", "/", "BOT", "MONITOR", 20);
        insert("c", 3, 3, "203.0.113.3", "/", "DOS", "DENY", 50);

        JsonNode body = summary("from=" + FROM + "&to=" + TO).getBody();

        assertThat(body.path("configId").isNull()).isTrue();
        assertThat(body.path("totalEvents").asLong()).isEqualTo(3);
        assertThat(body.path("byCategory").path("BOT").path("count").asLong()).isEqualTo(2);
        assertThat(body.path("byCategory").path("BOT").path("avgThreatScore").asDouble()).isEqualTo(15.0);
    }

    @Test
    void anOffsetInTheRequestSelectsTheSameRangeAsUtc() {
        insert("a", 1, 1, "203.0.113.1", "/", "BOT", "MONITOR", 10);

        // 16:00+02:00 is 14:00Z; the '+' must be URL-encoded, or it arrives as a space
        JsonNode body = summary("from=2026-05-20T16:00:00%2B02:00&to=2026-05-20T17:00:00%2B02:00").getBody();

        assertThat(body.path("totalEvents").asLong()).isEqualTo(1);
        assertThat(body.path("timeRange").path("from").asText()).isEqualTo("2026-05-20T14:00:00Z");
    }

    /** 12 different IPs: all of them count in the total, but only 10 are listed. */
    @Test
    void listsAtMostTenAttackersAndPaths() {
        for (int i = 1; i <= 12; i++) {
            insert("ip-" + i, 1, i, "203.0.113." + i, "/p" + i, "BOT", "MONITOR", 10);
        }

        JsonNode body = summary("from=" + FROM + "&to=" + TO).getBody();

        assertThat(body.path("totalEvents").asLong()).isEqualTo(12);
        assertThat(body.path("topAttackers")).hasSize(10);
        assertThat(body.path("topTargetedPaths")).hasSize(10);
    }

    @Test
    void anEmptyRangeGivesZeroAndEmptyCollections() {
        JsonNode body = summary("from=" + FROM + "&to=" + TO).getBody();

        assertThat(body.path("totalEvents").asLong()).isZero();
        assertThat(body.path("byCategory").isEmpty()).isTrue();
        assertThat(body.path("byAction").isEmpty()).isTrue();
        assertThat(body.path("topAttackers").isEmpty()).isTrue();
        assertThat(body.path("topTargetedPaths").isEmpty()).isTrue();
    }

    /** Both problems are in one response. */
    @Test
    void invalidParametersGet400() {
        ResponseEntity<JsonNode> response = summary("configId=-1&from=" + TO + "&to=" + FROM);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode errors = response.getBody().path("errors");
        assertThat(errors).hasSize(2);
        assertThat(errors.path(0).path("field").asText()).isEqualTo("configId");
        assertThat(errors.path(1).path("field").asText()).isEqualTo("to");
        assertThat(errors.path(1).path("message").asText()).isEqualTo("must be after from");
    }

    /** Clients do send "everything until the year 9999". A year Java accepts but nobody means used to give a 500. */
    @Test
    void extremeYearsGiveAnAnswerOrA400() {
        insert("a", 1, 1, "203.0.113.1", "/", "BOT", "MONITOR", 10);

        assertThat(summary("from=0001-01-01T00:00:00Z&to=9999-12-31T23:59:59Z").getBody().path("totalEvents").asLong())
                .isEqualTo(1);

        ResponseEntity<JsonNode> absurd = summary("from=-999999999-01-01T00:00:00Z&to=" + TO);
        assertThat(absurd.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(absurd.getBody().path("errors").path(0).path("field").asText()).isEqualTo("from");
    }

    /** Takes a ready URI, so what the test encoded (such as %2B) isn't encoded a second time. */
    private ResponseEntity<JsonNode> summary(String query) {
        return http.getForEntity(URI.create(http.getRootUri() + "/v1/stats/summary?" + query), JsonNode.class);
    }

    /** The names of an object's fields in the order of the JSON, to check that the largest comes first. */
    private static List<String> fieldNames(JsonNode object) {
        List<String> names = new ArrayList<>();
        object.fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** An event {@code minute} minutes after {@link #FROM}. */
    private void insert(String eventId, long configId, int minute, String clientIp, String path, String category,
                        String action, int threatScore) {
        insertAt(eventId, configId, FROM.plus(Duration.ofMinutes(minute)), clientIp, path, category, action, threatScore);
    }

    private void insertAt(String eventId, long configId, Instant timestamp, String clientIp, String path,
                          String category, String action, int threatScore) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, timestamp, clientIp, path, category, action, threatScore);
    }
}
