package com.miniwsa.stream;

import org.apache.spark.sql.SparkSession;

import java.time.Instant;

/** Builders shared by the tests: Kafka-style JSON messages and a small local Spark. */
public final class TestEvents {

    private TestEvents() {
    }

    /** A message as the API publishes it. The score of this event is 40 (HIGH 30 + ALERT 10), +15 if a repeat offender. */
    public static String json(String eventId, String clientIp, Instant timestamp) {
        return json(eventId, clientIp, timestamp, "HIGH", "ALERT", "/search");
    }

    public static String json(String eventId, String clientIp, Instant timestamp, String severity, String action, String path) {
        return """
                {"eventId":"%s","timestamp":"%s","configId":14227,"clientIp":"%s","hostname":"www.example.com",\
                "path":"%s","method":"GET","rule":{"id":"941100","name":"XSS","severity":"%s","category":"XSS"},\
                "action":"%s","geoLocation":{"country":"US","city":"Boston"},"receivedAt":"%s"}"""
                .formatted(eventId, timestamp, clientIp, path, severity, action, timestamp.plusSeconds(1));
    }

    public static SparkSession localSpark() {
        return SparkSession.builder()
                .master("local[2]")
                .config("spark.sql.session.timeZone", "UTC")
                .config("spark.sql.shuffle.partitions", 2)
                .config("spark.ui.enabled", "false")
                .getOrCreate();
    }
}
