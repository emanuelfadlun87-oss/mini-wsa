package com.miniwsa.generator;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Severity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The JSON is the contract with the ingest API: field names, ISO times, exact enum names, nesting. */
class JsonTest {

    /** The sample event from the assignment, compared as text: names, order and nesting. */
    @Test
    void writesTheAssignmentsEventShapeExactly() {
        GeneratedEvent event = new GeneratedEvent("evt-00132", Instant.parse("2026-05-20T14:32:10Z"), 14227,
                "pol_web1", "203.0.113.42", "www.example.com", "/api/v1/login", "POST", 403,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                new GeneratedEvent.Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected",
                        Severity.CRITICAL, Category.INJECTION),
                Action.DENY, new GeneratedEvent.GeoLocation("CN", "Beijing"), 1024L, 256L);

        assertThat(Json.array(List.of(event))).isEqualTo("""
                [{"eventId":"evt-00132","timestamp":"2026-05-20T14:32:10Z","configId":14227,"policyId":"pol_web1",\
                "clientIp":"203.0.113.42","hostname":"www.example.com","path":"/api/v1/login","method":"POST",\
                "statusCode":403,"userAgent":"Mozilla/5.0 (Windows NT 10.0; Win64; x64)",\
                "rule":{"id":"950001","name":"SQL_INJECTION","message":"SQL Injection Attack Detected",\
                "severity":"CRITICAL","category":"INJECTION"},"action":"DENY",\
                "geoLocation":{"country":"CN","city":"Beijing"},"requestSize":1024,"responseSize":256}]""");
    }

    /** A missing value isn't written as null. receivedAt is for the server to set. */
    @Test
    void leavesOutEmptyOptionalFieldsAndHasNoReceivedAt() {
        GeneratedEvent event = new GeneratedEvent("e", Instant.parse("2026-05-20T14:32:10.123Z"), 1, null, "2001:db8::1",
                "h", "/", "GET", null, null, new GeneratedEvent.Rule("1", null, null, Severity.LOW, Category.BOT),
                Action.MONITOR, new GeneratedEvent.GeoLocation("US", null), null, null);

        assertThat(Json.array(List.of(event))).isEqualTo("""
                [{"eventId":"e","timestamp":"2026-05-20T14:32:10.123Z","configId":1,"clientIp":"2001:db8::1",\
                "hostname":"h","path":"/","method":"GET","rule":{"id":"1","severity":"LOW","category":"BOT"},\
                "action":"MONITOR","geoLocation":{"country":"US"}}]""");
    }
}
