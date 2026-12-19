package com.miniwsa.stream.source;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

import static org.apache.spark.sql.functions.col;
import static org.apache.spark.sql.functions.from_json;

/**
 * Turns Kafka records into event rows: one column per field of {@link RawEventSchema}.
 *
 * <p>Kafka gives Spark each message as binary {@code key} and {@code value} columns (plus topic, partition,
 * offset, ...). The value is the event's JSON; the key (clientIp) is also inside it, so only the value is read.
 *
 * <p>A message that isn't valid JSON, or has no eventId, is dropped. The API validates every event before
 * publishing, so this only protects the job from messages written to the topic by something else.
 *
 * <p>{@link #toSecurityEvent} then turns a parsed row into the domain record, for scoring.
 */
public final class RawEventParser {

    private RawEventParser() {
    }

    public static Dataset<Row> parse(Dataset<Row> kafkaRecords) {
        return kafkaRecords
                // Bytes → text → one column "event" that holds the whole object.
                // Text that isn't JSON gives nulls, not an error.
                .select(from_json(col("value").cast("string"), RawEventSchema.SCHEMA, Map.of()).as("event"))
                // Open that object: one column per field (eventId, timestamp, ...).
                .select("event.*")
                .where(col("eventId").isNotNull());
    }

    /**
     * Converts a row produced by {@link #parse} into the domain record, which the scoring rules work on.
     *
     * @throws IllegalArgumentException if an enum value is unknown
     * @throws NullPointerException     if a required field is missing
     */
    public static SecurityEvent toSecurityEvent(Row row) {
        // The nested JSON objects are rows inside the row.
        Row rule = row.getAs("rule");
        Row geo = row.getAs("geoLocation");
        return new SecurityEvent(
                row.getAs("eventId"),
                instant(row.getAs("timestamp")),
                row.<Long>getAs("configId"),
                row.getAs("policyId"),
                row.getAs("clientIp"),
                row.getAs("hostname"),
                row.getAs("path"),
                row.getAs("method"),
                row.getAs("statusCode"),
                row.getAs("userAgent"),
                rule == null ? null : new Rule(
                        rule.getAs("id"),
                        rule.getAs("name"),
                        rule.getAs("message"),
                        Severity.valueOf(rule.getAs("severity")),
                        Category.valueOf(rule.getAs("category"))),
                Action.valueOf(row.getAs("action")),
                geo == null ? null : new GeoLocation(geo.getAs("country"), geo.getAs("city")),
                row.getAs("requestSize"),
                row.getAs("responseSize"),
                instant(row.getAs("receivedAt")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
