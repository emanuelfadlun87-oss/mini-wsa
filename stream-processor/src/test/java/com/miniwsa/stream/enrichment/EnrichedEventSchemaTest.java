package com.miniwsa.stream.enrichment;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import org.apache.spark.sql.Row;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The conversion from our Java record to a Spark row. A row holds values by position, so a wrong order would put them
 * in the wrong columns.
 */
class EnrichedEventSchemaTest {

    private static final Instant TIMESTAMP = Instant.parse("2026-05-20T14:32:10Z");
    private static final Instant RECEIVED_AT = Instant.parse("2026-05-20T14:32:11.123Z");

    @Test
    void putsEveryValueInItsColumn() {
        SecurityEvent event = new SecurityEvent("evt-1", TIMESTAMP, 14227L, "pol_web1", "203.0.113.42",
                "www.example.com", "/login", "POST", 403, "Mozilla/5.0",
                new Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION),
                Action.DENY, new GeoLocation("CN", "Beijing"), 1024L, 256L, RECEIVED_AT);

        Row row = EnrichedEventSchema.toRow(new EnrichedEvent(event, "SQL/Command Injection", 90));

        assertThat(row.size()).isEqualTo(EnrichedEventSchema.SCHEMA.size());
        assertThat(value(row, "event_id")).isEqualTo("evt-1");
        assertThat(value(row, "timestamp")).isEqualTo(Timestamp.from(TIMESTAMP));
        assertThat(value(row, "received_at")).isEqualTo(Timestamp.from(RECEIVED_AT));
        assertThat(value(row, "config_id")).isEqualTo(14227L);
        assertThat(value(row, "policy_id")).isEqualTo("pol_web1");
        assertThat(value(row, "client_ip")).isEqualTo("203.0.113.42");
        assertThat(value(row, "hostname")).isEqualTo("www.example.com");
        assertThat(value(row, "path")).isEqualTo("/login");
        assertThat(value(row, "method")).isEqualTo("POST");
        assertThat(value(row, "status_code")).isEqualTo(403);
        assertThat(value(row, "user_agent")).isEqualTo("Mozilla/5.0");
        assertThat(value(row, "rule_id")).isEqualTo("950001");
        assertThat(value(row, "rule_name")).isEqualTo("SQL_INJECTION");
        assertThat(value(row, "rule_message")).isEqualTo("SQL Injection Attack Detected");
        assertThat(value(row, "severity")).isEqualTo("CRITICAL");
        assertThat(value(row, "category")).isEqualTo("INJECTION");
        assertThat(value(row, "action")).isEqualTo("DENY");
        assertThat(value(row, "country")).isEqualTo("CN");
        assertThat(value(row, "city")).isEqualTo("Beijing");
        assertThat(value(row, "request_size")).isEqualTo(1024L);
        assertThat(value(row, "response_size")).isEqualTo(256L);
        assertThat(value(row, "attack_type")).isEqualTo("SQL/Command Injection");
        assertThat(value(row, "threat_score")).isEqualTo(90);
    }

    /** geoLocation is one object in the event but two columns in the table. */
    @Test
    void missingGeoLocationGivesNullCountryAndCity() {
        SecurityEvent event = new SecurityEvent("evt-2", TIMESTAMP, 1L, null, "2001:db8::1", "h", "/", "GET",
                null, null, new Rule("1", null, null, Severity.LOW, Category.BOT), Action.MONITOR,
                null, null, null, RECEIVED_AT);

        Row row = EnrichedEventSchema.toRow(new EnrichedEvent(event, "Bot Activity", 10));

        assertThat(value(row, "country")).isNull();
        assertThat(value(row, "city")).isNull();
        assertThat(value(row, "status_code")).isNull();
    }

    /** Reads a value by the column's name, to check it against the schema's order. */
    private static Object value(Row row, String column) {
        return row.get(EnrichedEventSchema.SCHEMA.fieldIndex(column));
    }
}
