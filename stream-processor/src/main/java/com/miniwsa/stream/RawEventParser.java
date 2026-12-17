package com.miniwsa.stream;

import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;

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
 */
public final class RawEventParser {

    private RawEventParser() {
    }

    public static Dataset<Row> parse(Dataset<Row> kafkaRecords) {
        return kafkaRecords
                .select(from_json(col("value").cast("string"), RawEventSchema.SCHEMA, Map.of()).as("event"))
                .select("event.*")
                .where(col("eventId").isNotNull());
    }
}
