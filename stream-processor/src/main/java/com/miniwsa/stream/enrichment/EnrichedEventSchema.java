package com.miniwsa.stream.enrichment;

import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.RowFactory;
import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.StructType;

import java.sql.Timestamp;
import java.time.Instant;

/**
 * The stream processor's output: one flat row per enriched event.
 *
 * <p>Column names and order are those of the ClickHouse table {@code security_events}
 * ({@code clickhouse/init/01-security-events.sql}), so the rows can be written to it as they are.
 * The nested rule and geoLocation become flat columns ({@code rule_id}, {@code country}, ...), as in the table.
 */
public final class EnrichedEventSchema {

    // The last argument is "may it be null?": false for required columns, left out (= true) for optional ones.
    public static final StructType SCHEMA = new StructType()
            .add("event_id", DataTypes.StringType, false)
            .add("timestamp", DataTypes.TimestampType, false)
            .add("received_at", DataTypes.TimestampType, false)
            .add("config_id", DataTypes.LongType, false)
            .add("policy_id", DataTypes.StringType)
            .add("client_ip", DataTypes.StringType, false)
            .add("hostname", DataTypes.StringType, false)
            .add("path", DataTypes.StringType, false)
            .add("method", DataTypes.StringType, false)
            .add("status_code", DataTypes.IntegerType)
            .add("user_agent", DataTypes.StringType)
            .add("rule_id", DataTypes.StringType, false)
            .add("rule_name", DataTypes.StringType)
            .add("rule_message", DataTypes.StringType)
            .add("severity", DataTypes.StringType, false)
            .add("category", DataTypes.StringType, false)
            .add("action", DataTypes.StringType, false)
            .add("country", DataTypes.StringType)
            .add("city", DataTypes.StringType)
            .add("request_size", DataTypes.LongType)
            .add("response_size", DataTypes.LongType)
            .add("attack_type", DataTypes.StringType, false)
            .add("threat_score", DataTypes.IntegerType, false);

    private EnrichedEventSchema() {
    }

    /** The values must be in the same order as {@link #SCHEMA}; {@code EnrichedEventSchemaTest} checks it. */
    public static Row toRow(EnrichedEvent enriched) {
        SecurityEvent event = enriched.event();
        Rule rule = event.rule();
        GeoLocation geo = event.geoLocation();
        return RowFactory.create(
                event.eventId(),
                timestamp(event.timestamp()),
                timestamp(event.receivedAt()),
                event.configId(),
                event.policyId(),
                event.clientIp(),
                event.hostname(),
                event.path(),
                event.method(),
                event.statusCode(),
                event.userAgent(),
                rule.id(),
                rule.name(),
                rule.message(),
                rule.severity().name(),
                rule.category().name(),
                event.action().name(),
                geo == null ? null : geo.country(),
                geo == null ? null : geo.city(),
                event.requestSize(),
                event.responseSize(),
                enriched.attackType(),
                enriched.threatScore());
    }

    // Spark's Row API uses java.sql.Timestamp for TimestampType (unless the Java 8 time API option is on).
    private static Timestamp timestamp(Instant instant) {
        return Timestamp.from(instant);
    }
}
