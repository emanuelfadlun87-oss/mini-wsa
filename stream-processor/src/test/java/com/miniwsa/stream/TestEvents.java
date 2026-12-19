package com.miniwsa.stream;

import org.apache.spark.sql.SparkSession;

import java.time.Instant;

/** Builders shared by the tests: Kafka-style JSON messages and a small local Spark. */
public final class TestEvents {

    private TestEvents() {
    }

    /** A message as the API publishes it. Its score is 40 (HIGH 30 + ALERT 10), +15 if a repeat offender. */
    public static String json(String eventId, String clientIp, Instant timestamp) {
        return json(eventId, clientIp, timestamp, "HIGH", "ALERT", "/search");
    }

    /** The same message with the three fields that decide the score. */
    public static String json(String eventId, String clientIp, Instant timestamp, String severity, String action, String path) {
        return """
                {"eventId":"%s","timestamp":"%s","configId":14227,"clientIp":"%s","hostname":"www.example.com",\
                "path":"%s","method":"GET","rule":{"id":"941100","name":"XSS","severity":"%s","category":"XSS"},\
                "action":"%s","geoLocation":{"country":"US","city":"Boston"},"receivedAt":"%s"}"""
                .formatted(eventId, timestamp, clientIp, path, severity, action, timestamp.plusSeconds(1));
    }

    /** Spark inside the test's own JVM, with 2 threads. Few partitions and no web UI, so it starts and runs faster. */
    public static SparkSession localSpark() {
        return SparkSession.builder()
                .master("local[2]")
                .config("spark.sql.session.timeZone", "UTC")
                .config("spark.sql.shuffle.partitions", 2)
                .config("spark.ui.enabled", "false")
                .getOrCreate();
    }
}
