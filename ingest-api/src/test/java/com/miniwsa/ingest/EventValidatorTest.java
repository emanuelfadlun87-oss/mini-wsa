package com.miniwsa.ingest;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.ingest.dto.GeoLocationRequest;
import com.miniwsa.ingest.dto.RuleRequest;
import com.miniwsa.ingest.dto.SecurityEventRequest;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * All the validation rules of an event, without HTTP: the validator is called directly.
 *
 * <p>Uses the real Jakarta Validation, so the annotations on the request records are tested too, and a fixed clock, so
 * "5 minutes in the future" is always the same moment.
 */
class EventValidatorTest {

    private static final Instant NOW = Instant.parse("2026-05-20T14:40:00Z");

    // Building the factory is slow, so it's made once for all the tests of this class.
    private static ValidatorFactory factory;
    private static EventValidator eventValidator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        eventValidator = new EventValidator(factory.getValidator(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    /** The sample event from the assignment. */
    private static SecurityEventRequest validEvent() {
        return new SecurityEventRequest(
                "evt-00132", "2026-05-20T14:32:10Z", 14227L, "pol_web1", "203.0.113.42", "www.example.com",
                "/api/v1/login", "POST", 403, "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                new RuleRequest("950001", "SQL_INJECTION", "SQL Injection Attack Detected", "CRITICAL", "INJECTION"),
                "DENY", new GeoLocationRequest("CN", "Beijing"), 1024L, 256L);
    }

    /** Copies of an event with one field changed: records can't be modified, so each helper builds a new one. */
    private static SecurityEventRequest withAction(SecurityEventRequest e, String action) {
        return new SecurityEventRequest(e.eventId(), e.timestamp(), e.configId(), e.policyId(), e.clientIp(),
                e.hostname(), e.path(), e.method(), e.statusCode(), e.userAgent(), e.rule(), action,
                e.geoLocation(), e.requestSize(), e.responseSize());
    }

    private static SecurityEventRequest withTimestamp(SecurityEventRequest e, String timestamp) {
        return new SecurityEventRequest(e.eventId(), timestamp, e.configId(), e.policyId(), e.clientIp(),
                e.hostname(), e.path(), e.method(), e.statusCode(), e.userAgent(), e.rule(), e.action(),
                e.geoLocation(), e.requestSize(), e.responseSize());
    }

    private static SecurityEventRequest withStatusCode(SecurityEventRequest e, Integer statusCode) {
        return new SecurityEventRequest(e.eventId(), e.timestamp(), e.configId(), e.policyId(), e.clientIp(),
                e.hostname(), e.path(), e.method(), statusCode, e.userAgent(), e.rule(), e.action(),
                e.geoLocation(), e.requestSize(), e.responseSize());
    }

    /** Every free-text field filled with {@code n} letters. */
    private static SecurityEventRequest withTextsOfLength(int n) {
        String text = "x".repeat(n);
        SecurityEventRequest e = validEvent();
        return new SecurityEventRequest(text, e.timestamp(), e.configId(), text, e.clientIp(), text, text, text,
                e.statusCode(), text, new RuleRequest(text, text, text, "LOW", "BOT"), e.action(),
                new GeoLocationRequest(text, text), e.requestSize(), e.responseSize());
    }

    /** Strings become an Instant and enums, and receivedAt is the server's time, not the client's. */
    @Test
    void convertsValidEventToDomainWithReceivedAt() {
        ValidationResult result = eventValidator.validate(List.of(validEvent()));

        assertThat(result.hasErrors()).isFalse();
        SecurityEvent event = result.validEvents().getFirst();
        assertThat(event.eventId()).isEqualTo("evt-00132");
        assertThat(event.timestamp()).isEqualTo(Instant.parse("2026-05-20T14:32:10Z"));
        assertThat(event.rule().severity()).isEqualTo(Severity.CRITICAL);
        assertThat(event.rule().category()).isEqualTo(Category.INJECTION);
        assertThat(event.action()).isEqualTo(Action.DENY);
        assertThat(event.geoLocation().city()).isEqualTo("Beijing");
        assertThat(event.receivedAt()).isEqualTo(NOW);
    }

    @Test
    void acceptsEventWithOnlyRequiredFields() {
        var minimal = new SecurityEventRequest(
                "evt-1", "2026-05-20T14:32:10Z", 1L, null, "2001:db8::1", "www.example.com", "/", "GET",
                null, null, new RuleRequest("1", null, null, "LOW", "BOT"), "MONITOR", null, null, null);

        ValidationResult result = eventValidator.validate(List.of(minimal));

        assertThat(result.errors()).isEmpty();
        assertThat(result.validEvents().getFirst().geoLocation()).isNull();
    }

    @Test
    void storesOffsetTimestampsAsUtc() {
        var event = withTimestamp(validEvent(), "2026-05-20T16:32:10+02:00");

        assertThat(eventValidator.validate(List.of(event)).validEvents().getFirst().timestamp())
                .isEqualTo(Instant.parse("2026-05-20T14:32:10Z"));
    }

    /** All the errors come back at once, so the client can fix them in one go. */
    @Test
    void reportsEveryMissingRequiredField() {
        var empty = new SecurityEventRequest(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);

        ValidationResult result = eventValidator.validate(List.of(empty));

        assertThat(result.validEvents()).isEmpty();
        assertThat(result.errors())
                .extracting(ValidationError::field)
                .containsExactly("action", "clientIp", "configId", "eventId", "hostname", "method",
                        "path", "rule", "timestamp");
        assertThat(result.errors()).allSatisfy(e -> assertThat(e.message()).isEqualTo("is required"));
    }

    /** The field name is the path in the JSON (rule.severity), so the client finds it at once. */
    @Test
    void reportsNestedRuleFieldsWithTheirPath() {
        var e = validEvent();
        var badRule = new SecurityEventRequest(e.eventId(), e.timestamp(), e.configId(), e.policyId(),
                e.clientIp(), e.hostname(), e.path(), e.method(), e.statusCode(), e.userAgent(),
                new RuleRequest("950001", null, null, "critical", null), e.action(),
                e.geoLocation(), e.requestSize(), e.responseSize());

        assertThat(eventValidator.validate(List.of(badRule)).errors())
                .containsExactly(
                        new ValidationError(0, "evt-00132", "rule.category", "is required"),
                        new ValidationError(0, "evt-00132", "rule.severity",
                                "must be one of CRITICAL, HIGH, MEDIUM, LOW"));
    }

    @Test
    void rejectsLowercaseEnumValue() {
        assertThat(eventValidator.validate(List.of(withAction(validEvent(), "deny"))).errors())
                .containsExactly(new ValidationError(0, "evt-00132", "action", "must be one of DENY, ALERT, MONITOR"));
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 200, 403, 599})
    void acceptsHttpStatusCodes(int statusCode) {
        assertThat(eventValidator.validate(List.of(withStatusCode(validEvent(), statusCode))).errors()).isEmpty();
    }

    /** 100000 doesn't fit ClickHouse's UInt16 column: it used to be stored as 34464, without any error. */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 99, 600, 100_000})
    void rejectsNumbersThatAreNotHttpStatusCodes(int statusCode) {
        assertThat(eventValidator.validate(List.of(withStatusCode(validEvent(), statusCode))).errors())
                .containsExactly(new ValidationError(0, "evt-00132", "statusCode", "must be between 100 and 599"));
    }

    @Test
    void limitsTheLengthOfEveryTextField() {
        assertThat(eventValidator.validate(List.of(withTextsOfLength(256))).errors()).isEmpty();

        assertThat(eventValidator.validate(List.of(withTextsOfLength(257))).errors())
                .allSatisfy(e -> assertThat(e.message()).isEqualTo("must be at most 256 characters"))
                .extracting(ValidationError::field)
                .containsExactly("eventId", "geoLocation.city", "geoLocation.country", "hostname", "method",
                        "policyId", "rule.id", "rule.name");

        // The fields that can be long in a real attack have a higher limit.
        assertThat(eventValidator.validate(List.of(withTextsOfLength(8_193))).errors())
                .filteredOn(e -> e.message().equals("must be at most 8192 characters"))
                .extracting(ValidationError::field)
                .containsExactly("path", "rule.message", "userAgent");
    }

    @Test
    void rejectsTimestampWithoutZone() {
        assertThat(eventValidator.validate(List.of(withTimestamp(validEvent(), "2026-05-20T14:32:10"))).errors())
                .extracting(ValidationError::field)
                .containsExactly("timestamp");
    }

    /** Clocks of different machines are never exactly equal, so a small difference is allowed. */
    @Test
    void acceptsTimestampUpToFiveMinutesInTheFuture() {
        var event = withTimestamp(validEvent(), NOW.plus(EventValidator.MAX_CLOCK_SKEW).toString());

        assertThat(eventValidator.validate(List.of(event)).errors()).isEmpty();
    }

    @Test
    void rejectsTimestampMoreThanFiveMinutesInTheFuture() {
        var event = withTimestamp(validEvent(), NOW.plus(EventValidator.MAX_CLOCK_SKEW).plusSeconds(1).toString());

        assertThat(eventValidator.validate(List.of(event)).errors())
                .containsExactly(new ValidationError(0, "evt-00132", "timestamp",
                        "must not be more than 5 minutes in the future"));
    }

    /** The second of three events is bad: its position (counted from 0) is in the error, and the others stay valid. */
    @Test
    void reportsErrorsWithTheirIndexInABatch() {
        var batch = List.of(validEvent(), withAction(validEvent(), "BLOCK"), validEvent());

        ValidationResult result = eventValidator.validate(batch);

        assertThat(result.validEvents()).hasSize(2);
        assertThat(result.errors())
                .singleElement()
                .satisfies(error -> {
                    assertThat(error.index()).isEqualTo(1);
                    assertThat(error.field()).isEqualTo("action");
                });
    }

    /** The JSON [ {...}, null ] is valid JSON, so it has to be handled. Arrays.asList because List.of refuses null. */
    @Test
    void reportsNullElementInABatch() {
        ValidationResult result = eventValidator.validate(Arrays.asList(validEvent(), null));

        assertThat(result.errors()).containsExactly(new ValidationError(1, null, null, "event must not be null"));
    }

    /** The clock is read once per request. */
    @Test
    void givesTheWholeBatchTheSameReceivedAt() {
        ValidationResult result = eventValidator.validate(List.of(validEvent(), validEvent()));

        assertThat(result.validEvents()).extracting(SecurityEvent::receivedAt).containsOnly(NOW);
    }
}
