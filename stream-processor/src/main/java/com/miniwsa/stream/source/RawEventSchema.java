package com.miniwsa.stream.source;

import org.apache.spark.sql.types.DataTypes;
import org.apache.spark.sql.types.StructType;

/**
 * The schema of a message in the {@code raw-events} topic: a {@code SecurityEvent} as the ingest API writes it
 * (field names in camelCase, times as ISO-8601 strings in UTC).
 *
 * <p>Declared explicitly instead of inferred: a streaming query can't sample its input to guess a schema, and an
 * explicit schema is the contract with the API. A field missing from a message becomes {@code null}; a field
 * not listed here is ignored.
 */
public final class RawEventSchema {

    // The nested objects of the JSON: "rule" and "geoLocation".
    private static final StructType RULE = new StructType()
            .add("id", DataTypes.StringType)
            .add("name", DataTypes.StringType)
            .add("message", DataTypes.StringType)
            .add("severity", DataTypes.StringType)   // enums stay strings in Spark; the domain record parses them
            .add("category", DataTypes.StringType);

    private static final StructType GEO_LOCATION = new StructType()
            .add("country", DataTypes.StringType)
            .add("city", DataTypes.StringType);

    public static final StructType SCHEMA = new StructType()
            .add("eventId", DataTypes.StringType)
            // Spark converts the ISO-8601 text to a real timestamp, which the watermark needs.
            .add("timestamp", DataTypes.TimestampType)
            .add("configId", DataTypes.LongType)
            .add("policyId", DataTypes.StringType)
            .add("clientIp", DataTypes.StringType)
            .add("hostname", DataTypes.StringType)
            .add("path", DataTypes.StringType)
            .add("method", DataTypes.StringType)
            .add("statusCode", DataTypes.IntegerType)
            .add("userAgent", DataTypes.StringType)
            .add("rule", RULE)
            .add("action", DataTypes.StringType)
            .add("geoLocation", GEO_LOCATION)
            .add("requestSize", DataTypes.LongType)
            .add("responseSize", DataTypes.LongType)
            .add("receivedAt", DataTypes.TimestampType);

    private RawEventSchema() {
    }
}
