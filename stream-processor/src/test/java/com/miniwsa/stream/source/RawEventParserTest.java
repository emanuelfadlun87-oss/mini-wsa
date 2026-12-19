package com.miniwsa.stream.source;

import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the parser on a small batch DataFrame shaped like Kafka's records (a binary {@code value} column).
 * The same transformation runs on the stream, so a batch test is enough to check the parsing.
 */
class RawEventParserTest {

    private static SparkSession spark;

    /** A message exactly as the ingest API publishes it (all fields, times as ISO-8601 strings). */
    private static final String FULL_EVENT = """
            {"eventId":"evt-00132","timestamp":"2026-05-20T14:32:10Z","configId":14227,"policyId":"pol_web1",
             "clientIp":"203.0.113.42","hostname":"www.example.com","path":"/api/v1/login","method":"POST",
             "statusCode":403,"userAgent":"Mozilla/5.0",
             "rule":{"id":"950001","name":"SQL_INJECTION","message":"SQL Injection Attack Detected",
                     "severity":"CRITICAL","category":"INJECTION"},
             "action":"DENY","geoLocation":{"country":"CN","city":"Beijing"},
             "requestSize":1024,"responseSize":256,"receivedAt":"2026-05-20T14:32:11.123456789Z"}
            """;

    /** Spark inside the test's own JVM, with one thread. In UTC, like the real job. */
    @BeforeAll
    static void startSpark() {
        spark = SparkSession.builder()
                .master("local[1]")
                .config("spark.sql.session.timeZone", "UTC")
                .config("spark.ui.enabled", "false")
                .getOrCreate();
    }

    @AfterAll
    static void stopSpark() {
        spark.stop();
    }

    /** The contract with the ingest API, field by field: the two modules share no class for it. */
    @Test
    void parsesEveryFieldOfAnEvent() {
        List<Row> rows = parse(FULL_EVENT);

        assertThat(rows).hasSize(1);
        Row event = rows.getFirst();
        assertThat(event.<String>getAs("eventId")).isEqualTo("evt-00132");
        assertThat(event.<Timestamp>getAs("timestamp").toInstant()).isEqualTo(Instant.parse("2026-05-20T14:32:10Z"));
        assertThat(event.<Long>getAs("configId")).isEqualTo(14227L);
        assertThat(event.<String>getAs("policyId")).isEqualTo("pol_web1");
        assertThat(event.<String>getAs("clientIp")).isEqualTo("203.0.113.42");
        assertThat(event.<String>getAs("hostname")).isEqualTo("www.example.com");
        assertThat(event.<String>getAs("path")).isEqualTo("/api/v1/login");
        assertThat(event.<String>getAs("method")).isEqualTo("POST");
        assertThat(event.<Integer>getAs("statusCode")).isEqualTo(403);
        assertThat(event.<String>getAs("userAgent")).isEqualTo("Mozilla/5.0");
        assertThat(event.<String>getAs("action")).isEqualTo("DENY");
        assertThat(event.<Long>getAs("requestSize")).isEqualTo(1024L);
        assertThat(event.<Long>getAs("responseSize")).isEqualTo(256L);

        Row rule = event.getAs("rule");
        assertThat(rule.<String>getAs("id")).isEqualTo("950001");
        assertThat(rule.<String>getAs("name")).isEqualTo("SQL_INJECTION");
        assertThat(rule.<String>getAs("message")).isEqualTo("SQL Injection Attack Detected");
        assertThat(rule.<String>getAs("severity")).isEqualTo("CRITICAL");
        assertThat(rule.<String>getAs("category")).isEqualTo("INJECTION");

        Row geo = event.getAs("geoLocation");
        assertThat(geo.<String>getAs("country")).isEqualTo("CN");
        assertThat(geo.<String>getAs("city")).isEqualTo("Beijing");
    }

    @Test
    void keepsMicrosecondsOfReceivedAt() {
        // The API's clock has nanosecond precision; Spark timestamps keep microseconds.
        Row event = parse(FULL_EVENT).getFirst();

        assertThat(event.<Timestamp>getAs("receivedAt").toInstant())
                .isEqualTo(Instant.parse("2026-05-20T14:32:11.123456Z"));
    }

    @Test
    void optionalFieldsMayBeNullOrMissing() {
        String minimal = """
                {"eventId":"evt-2","timestamp":"2026-05-20T14:32:10Z","configId":1,"policyId":null,
                 "clientIp":"2001:db8::1","hostname":"h","path":"/","method":"GET",
                 "rule":{"id":"1","severity":"LOW","category":"BOT"},"action":"MONITOR",
                 "receivedAt":"2026-05-20T14:32:11Z"}
                """;

        Row event = parse(minimal).getFirst();

        assertThat(event.<String>getAs("policyId")).isNull();
        assertThat(event.<Integer>getAs("statusCode")).isNull();
        assertThat(event.<Row>getAs("geoLocation")).isNull();
        assertThat(event.<Long>getAs("requestSize")).isNull();
        assertThat(event.<Row>getAs("rule").<String>getAs("name")).isNull();
    }

    /** Not JSON, JSON of something else, and nothing at all: only the real event stays, and the stream goes on. */
    @Test
    void dropsMessagesThatAreNotEvents() {
        List<Row> rows = parse("not json", "{\"hello\":\"world\"}", "", FULL_EVENT);

        assertThat(rows).extracting(row -> row.<String>getAs("eventId")).containsExactly("evt-00132");
    }

    /** Builds a DataFrame with a binary "value" column, like Kafka's, and parses it. */
    private static List<Row> parse(String... messages) {
        Dataset<Row> kafkaRecords = spark
                .createDataset(List.of(messages), Encoders.STRING())
                .selectExpr("CAST(value AS BINARY) AS value");
        return RawEventParser.parse(kafkaRecords).collectAsList();
    }
}
