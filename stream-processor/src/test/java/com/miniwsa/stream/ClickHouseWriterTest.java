package com.miniwsa.stream;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Writes batches with {@link ClickHouseWriter} to a real ClickHouse, started by Testcontainers with the same image
 * and the same init script as docker-compose.yml, and reads the rows back. This also checks that the Spark output
 * schema matches the real table.
 */
@Testcontainers
class ClickHouseWriterTest {

    private static final String USER = "mini_wsa";
    private static final String PASSWORD = "mini_wsa";

    @Container
    static final GenericContainer<?> clickHouse = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
            .withEnv("CLICKHOUSE_DB", "mini_wsa")
            .withEnv("CLICKHOUSE_USER", USER)
            .withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../clickhouse/init/01-security-events.sql"),
                    "/docker-entrypoint-initdb.d/01-security-events.sql")
            .withExposedPorts(8123)
            // The init script runs on a temporary server first; the HTTP port answers once the real one is up.
            .waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200));

    private static SparkSession spark;
    private static ClickHouseWriter writer;

    private static final Instant TIMESTAMP = Instant.parse("2026-05-20T14:32:10.250Z");
    private static final Instant RECEIVED_AT = Instant.parse("2026-05-20T14:32:11.123Z");

    @BeforeAll
    static void start() {
        spark = TestEvents.localSpark();
        writer = new ClickHouseWriter(jdbcUrl(), USER, PASSWORD);
    }

    @AfterAll
    static void stop() {
        spark.stop();
    }

    @BeforeEach
    void emptyTable() throws SQLException {
        execute("TRUNCATE TABLE security_events");
    }

    @Test
    void storesEveryColumn() throws SQLException {
        writer.call(batch(fullEvent("evt-1")), 0L);

        try (Connection connection = connect(); Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery("""
                     SELECT *, toUnixTimestamp64Milli(timestamp) AS ts_ms, toUnixTimestamp64Milli(received_at) AS rcv_ms
                     FROM security_events""")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getString("event_id")).isEqualTo("evt-1");
            // The exact instant, whatever the time zone of this machine (stored as UTC epoch milliseconds).
            assertThat(row.getLong("ts_ms")).isEqualTo(TIMESTAMP.toEpochMilli());
            assertThat(row.getLong("rcv_ms")).isEqualTo(RECEIVED_AT.toEpochMilli());
            assertThat(row.getLong("config_id")).isEqualTo(14227L);
            assertThat(row.getString("policy_id")).isEqualTo("pol_web1");
            assertThat(row.getString("client_ip")).isEqualTo("203.0.113.42");
            assertThat(row.getString("hostname")).isEqualTo("www.example.com");
            assertThat(row.getString("path")).isEqualTo("/login");
            assertThat(row.getString("method")).isEqualTo("POST");
            assertThat(row.getInt("status_code")).isEqualTo(403);
            assertThat(row.getString("user_agent")).isEqualTo("Mozilla/5.0");
            assertThat(row.getString("rule_id")).isEqualTo("950001");
            assertThat(row.getString("rule_name")).isEqualTo("SQL_INJECTION");
            assertThat(row.getString("rule_message")).isEqualTo("SQL Injection Attack Detected");
            assertThat(row.getString("severity")).isEqualTo("CRITICAL");
            assertThat(row.getString("category")).isEqualTo("INJECTION");
            assertThat(row.getString("action")).isEqualTo("DENY");
            assertThat(row.getString("country")).isEqualTo("CN");
            assertThat(row.getString("city")).isEqualTo("Beijing");
            assertThat(row.getLong("request_size")).isEqualTo(1024L);
            assertThat(row.getLong("response_size")).isEqualTo(256L);
            assertThat(row.getString("attack_type")).isEqualTo("SQL/Command Injection");
            assertThat(row.getInt("threat_score")).isEqualTo(90);
            assertThat(row.next()).isFalse();
        }
    }

    @Test
    void storesNullsForMissingOptionalFields() throws SQLException {
        SecurityEvent minimal = new SecurityEvent("evt-min", TIMESTAMP, 1L, null, "2001:db8::1", "h", "/", "GET",
                null, null, new Rule("1", null, null, Severity.LOW, Category.BOT), Action.MONITOR,
                null, null, null, RECEIVED_AT);
        writer.call(batch(EnrichedEventSchema.toRow(EnrichedEvent.enrich(minimal, false))), 0L);

        assertThat(queryLong("""
                SELECT count() FROM security_events
                WHERE policy_id IS NULL AND status_code IS NULL AND user_agent IS NULL AND rule_name IS NULL
                  AND rule_message IS NULL AND country IS NULL AND city IS NULL
                  AND request_size IS NULL AND response_size IS NULL""")).isEqualTo(1);
    }

    @Test
    void aReplayedBatchIsStoredOnce() throws SQLException {
        // After a crash between the insert and the checkpoint commit, Spark runs the same batch again.
        Dataset<Row> batch = batch(fullEvent("evt-1"), fullEvent("evt-2"));
        writer.call(batch, 7L);
        writer.call(batch, 7L);

        assertThat(queryLong("SELECT count() FROM security_events")).isEqualTo(4);        // before merging
        assertThat(queryLong("SELECT count() FROM security_events FINAL")).isEqualTo(2);  // what queries see
    }

    @Test
    void anEmptyBatchWritesNothing() throws SQLException {
        writer.call(batch(), 0L);

        assertThat(queryLong("SELECT count() FROM security_events")).isZero();
    }

    private static Row fullEvent(String eventId) {
        SecurityEvent event = new SecurityEvent(eventId, TIMESTAMP, 14227L, "pol_web1", "203.0.113.42",
                "www.example.com", "/login", "POST", 403, "Mozilla/5.0",
                new Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION),
                Action.DENY, new GeoLocation("CN", "Beijing"), 1024L, 256L, RECEIVED_AT);
        return EnrichedEventSchema.toRow(EnrichedEvent.enrich(event, true));
    }

    private static Dataset<Row> batch(Row... rows) {
        return spark.createDataFrame(List.of(rows), EnrichedEventSchema.SCHEMA).repartition(2);
    }

    private static String jdbcUrl() {
        return "jdbc:clickhouse://%s:%d/mini_wsa".formatted(clickHouse.getHost(), clickHouse.getMappedPort(8123));
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), USER, PASSWORD);
    }

    private static void execute(String sql) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static long queryLong(String sql) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }
}
