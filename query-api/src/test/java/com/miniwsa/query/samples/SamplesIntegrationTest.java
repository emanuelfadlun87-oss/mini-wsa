package com.miniwsa.query.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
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
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end test of the samples API: the whole query app on a real HTTP port, reading a real ClickHouse that
 * Testcontainers starts with the same image and init script as docker compose. Nothing is mocked: parameters, the
 * service, the SQL, the connection pool, the row mapping and the JSON all run as in production.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SamplesIntegrationTest {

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

    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    @Test
    void returnsAStoredEventWithEveryFieldOverHttp() {
        ClickHouseTestSupport.insert(jdbc, new EnrichedEvent(new SecurityEvent("evt-00132",
                Instant.parse("2026-05-20T14:32:10Z"), 14227, "pol_web1", "203.0.113.42", "www.example.com",
                "/api/v1/login", "POST", 403, "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                new Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION),
                Action.DENY, new GeoLocation("CN", "Beijing"), 1024L, 256L, Instant.parse("2026-05-20T14:32:11.204Z")),
                "SQL/Command Injection", 75));

        ResponseEntity<JsonNode> response = samples("");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = response.getBody();
        assertThat(body.path("total").asLong()).isEqualTo(1);
        assertThat(body.path("limit").asInt()).isEqualTo(20);
        assertThat(body.path("offset").asInt()).isZero();
        JsonNode event = body.path("events").path(0);
        assertThat(event.path("eventId").asText()).isEqualTo("evt-00132");
        assertThat(event.path("timestamp").asText()).isEqualTo("2026-05-20T14:32:10Z");
        assertThat(event.path("receivedAt").asText()).isEqualTo("2026-05-20T14:32:11.204Z");
        assertThat(event.path("configId").asLong()).isEqualTo(14227);
        assertThat(event.path("policyId").asText()).isEqualTo("pol_web1");
        assertThat(event.path("statusCode").asInt()).isEqualTo(403);
        assertThat(event.path("rule").path("severity").asText()).isEqualTo("CRITICAL");
        assertThat(event.path("rule").path("message").asText()).isEqualTo("SQL Injection Attack Detected");
        assertThat(event.path("geoLocation").path("city").asText()).isEqualTo("Beijing");
        assertThat(event.path("requestSize").asLong()).isEqualTo(1024);
        assertThat(event.path("attackType").asText()).isEqualTo("SQL/Command Injection");
        assertThat(event.path("threatScore").asInt()).isEqualTo(75);
    }

    /** Two events match. Each of the others is wrong in exactly one way, so every filter has to work. */
    @Test
    void appliesEveryFilterTogether() {
        insert("match-old", 14227, 1, "INJECTION", "DENY");
        insert("match-new", 14227, 2, "INJECTION", "DENY");
        insert("other-config", 999, 3, "INJECTION", "DENY");
        insert("other-category", 14227, 4, "XSS", "DENY");
        insert("other-action", 14227, 5, "INJECTION", "ALERT");
        insert("before-range", 14227, -1, "INJECTION", "DENY");
        insert("at-to", 14227, 60, "INJECTION", "DENY");

        JsonNode body = samples("configId=14227&from=" + T0 + "&to=" + T0.plusSeconds(3600)
                + "&category=INJECTION&action=DENY").getBody();

        assertThat(body.path("total").asLong()).isEqualTo(2);
        assertThat(ids(body)).containsExactly("match-new", "match-old");
    }

    /** Reads pages of 3 until the end: 3 + 3 + 1, nothing twice and nothing missing. */
    @Test
    void pagesThroughEveryEventOnceNewestFirst() {
        for (int i = 0; i < 7; i++) {
            insert("e" + i, 1, i, "BOT", "MONITOR");
        }
        insert("e0", 1, 0, "BOT", "MONITOR"); // a duplicate: listed and counted once

        List<String> seen = new ArrayList<>();
        for (int offset = 0; offset < 7; offset += 3) {
            JsonNode body = samples("limit=3&offset=" + offset).getBody();
            assertThat(body.path("total").asLong()).isEqualTo(7);
            assertThat(body.path("offset").asInt()).isEqualTo(offset);
            seen.addAll(ids(body));
        }

        assertThat(seen).containsExactly("e6", "e5", "e4", "e3", "e2", "e1", "e0");
    }

    @Test
    void anOffsetInTheRequestIsConvertedToUtc() {
        insert("inside", 1, 30, "BOT", "MONITOR");

        // 16:00+02:00 is 14:00Z; the '+' must be URL-encoded, or it arrives as a space
        JsonNode body = samples("from=2026-05-20T16:00:00%2B02:00&to=2026-05-20T17:00:00%2B02:00").getBody();

        assertThat(ids(body)).containsExactly("inside");
    }

    @Test
    void invalidParametersGet400() {
        ResponseEntity<JsonNode> response = samples("action=deny&limit=0");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode errors = response.getBody().path("errors");
        assertThat(errors).hasSize(2);
        assertThat(errors.path(0).path("field").asText()).isEqualTo("action");
        assertThat(errors.path(1).path("field").asText()).isEqualTo("limit");
    }

    /** Takes a ready URI, so what the test encoded (such as %2B) isn't encoded a second time. */
    private ResponseEntity<JsonNode> samples(String query) {
        return http.getForEntity(URI.create(http.getRootUri() + "/v1/events/samples?" + query), JsonNode.class);
    }

    /** The event ids of a page, in order: enough to see which events came back. */
    private static List<String> ids(JsonNode body) {
        List<String> ids = new ArrayList<>();
        body.path("events").forEach(e -> ids.add(e.path("eventId").asText()));
        return ids;
    }

    /** An event {@code minute} minutes after {@link #T0}. */
    private void insert(String eventId, long configId, int minute, String category, String action) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, T0.plusSeconds(60L * minute), "203.0.113.1", "/",
                category, action, 10);
    }
}
