package com.miniwsa.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class SecurityEventTest {

    private static final Instant TIMESTAMP = Instant.parse("2026-05-20T14:32:10Z");
    private static final Instant RECEIVED_AT = Instant.parse("2026-05-20T14:32:11Z");

    private static final Rule RULE = new Rule(
            "950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION);

    @Test
    void createsEventWithAllFields() {
        var event = new SecurityEvent(
                "evt-00132", TIMESTAMP, 14227L, "pol_web1", "203.0.113.42", "www.example.com",
                "/api/v1/login", "POST", 403, "Mozilla/5.0", RULE, Action.DENY,
                new GeoLocation("CN", "Beijing"), 1024L, 256L, RECEIVED_AT);

        assertThat(event.eventId()).isEqualTo("evt-00132");
        assertThat(event.rule().category()).isEqualTo(Category.INJECTION);
        assertThat(event.geoLocation().country()).isEqualTo("CN");
        assertThat(event.receivedAt()).isEqualTo(RECEIVED_AT);
    }

    @Test
    void optionalFieldsMayBeNull() {
        var event = new SecurityEvent(
                "evt-1", TIMESTAMP, 14227L, null, "2001:db8::1", "www.example.com",
                "/", "GET", null, null, new Rule("1", null, null, Severity.LOW, Category.BOT), Action.MONITOR,
                null, null, null, RECEIVED_AT);

        assertThat(event.policyId()).isNull();
        assertThat(event.statusCode()).isNull();
        assertThat(event.geoLocation()).isNull();
        assertThat(event.requestSize()).isNull();
    }

    @Test
    void rejectsMissingEventId() {
        assertThatNullPointerException()
                .isThrownBy(() -> new SecurityEvent(
                        null, TIMESTAMP, 14227L, null, "203.0.113.42", "www.example.com",
                        "/", "GET", null, null, RULE, Action.DENY, null, null, null, RECEIVED_AT))
                .withMessage("eventId is required");
    }

    @Test
    void rejectsMissingReceivedAt() {
        assertThatNullPointerException()
                .isThrownBy(() -> new SecurityEvent(
                        "evt-1", TIMESTAMP, 14227L, null, "203.0.113.42", "www.example.com",
                        "/", "GET", null, null, RULE, Action.DENY, null, null, null, null))
                .withMessage("receivedAt is required");
    }

    @Test
    void ruleRejectsMissingSeverity() {
        assertThatNullPointerException()
                .isThrownBy(() -> new Rule("950001", null, null, null, Category.INJECTION))
                .withMessage("rule.severity is required");
    }

    @Test
    void eventsWithSameValuesAreEqual() {
        var a = new SecurityEvent(
                "evt-1", TIMESTAMP, 1L, null, "203.0.113.42", "h", "/", "GET",
                null, null, RULE, Action.DENY, null, null, null, RECEIVED_AT);
        var b = new SecurityEvent(
                "evt-1", TIMESTAMP, 1L, null, "203.0.113.42", "h", "/", "GET",
                null, null, RULE, Action.DENY, null, null, null, RECEIVED_AT);

        assertThat(a).isEqualTo(b).hasSameHashCodeAs(b);
    }
}
