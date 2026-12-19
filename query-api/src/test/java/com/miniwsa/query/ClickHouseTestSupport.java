package com.miniwsa.query;

import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import java.time.Instant;

/**
 * A ClickHouse container like the one in docker-compose.yml (same image, credentials and init script), and a helper
 * to insert enriched events the way the stream processor stores them.
 */
public final class ClickHouseTestSupport {

    public static final String USER = "mini_wsa";
    public static final String PASSWORD = "mini_wsa";

    private ClickHouseTestSupport() {
    }

    /** Runs the real init script from the repository, so the tests use the same table as production. */
    public static GenericContainer<?> container() {
        return new GenericContainer<>("clickhouse/clickhouse-server:26.8")
                .withEnv("CLICKHOUSE_DB", "mini_wsa")
                .withEnv("CLICKHOUSE_USER", USER)
                .withEnv("CLICKHOUSE_PASSWORD", PASSWORD)
                .withCopyFileToContainer(
                        MountableFile.forHostPath("../clickhouse/init/01-security-events.sql"),
                        "/docker-entrypoint-initdb.d/01-security-events.sql")
                .withExposedPorts(8123)
                // The init script runs on a temporary server first; the HTTP port answers once the real one is up.
                .waitingFor(Wait.forHttp("/ping").forPort(8123).forStatusCode(200));
    }

    /** Docker gives the container a random free port on this machine, so the URL is only known once it runs. */
    public static String jdbcUrl(GenericContainer<?> clickHouse) {
        return "jdbc:clickhouse://%s:%d/mini_wsa".formatted(clickHouse.getHost(), clickHouse.getMappedPort(8123));
    }

    /** For the repository tests, which run without Spring and its connection pool. */
    public static JdbcTemplate jdbcTemplate(GenericContainer<?> clickHouse) {
        return new JdbcTemplate(new DriverManagerDataSource(jdbcUrl(clickHouse), USER, PASSWORD));
    }

    /**
     * Empties the table and stops background merges on it, so rows inserted separately stay separate parts: a
     * duplicate then really is two rows until a query reads with FINAL.
     */
    public static void resetTable(JdbcTemplate jdbc) {
        jdbc.execute("TRUNCATE TABLE security_events");
        jdbc.execute("SYSTEM STOP MERGES security_events");
    }

    /** Inserts one enriched event (one INSERT, so one data part). Only the columns the queries read vary. */
    public static void insert(JdbcTemplate jdbc, String eventId, long configId, Instant timestamp, String clientIp,
                              String path, String category, String action, int threatScore) {
        jdbc.update("""
                        INSERT INTO security_events
                            (event_id, timestamp, received_at, config_id, client_ip, hostname, path, method,
                             rule_id, severity, category, action, attack_type, threat_score)
                        VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'), fromUnixTimestamp64Milli(?, 'UTC'), ?, ?,
                                'www.example.com', ?, 'GET', '1', 'HIGH', ?, ?, 'test', ?)
                        """,
                eventId, timestamp.toEpochMilli(), timestamp.plusSeconds(1).toEpochMilli(), configId, clientIp,
                path, category, action, threatScore);
    }

    /** Inserts one enriched event with every column, the way the stream processor stores it (one INSERT, one part). */
    public static void insert(JdbcTemplate jdbc, EnrichedEvent enriched) {
        SecurityEvent e = enriched.event();
        jdbc.update("""
                        INSERT INTO security_events
                            (event_id, timestamp, received_at, config_id, policy_id, client_ip, hostname, path, method,
                             status_code, user_agent, rule_id, rule_name, rule_message, severity, category, action,
                             country, city, request_size, response_size, attack_type, threat_score)
                        VALUES (?, fromUnixTimestamp64Milli(?, 'UTC'), fromUnixTimestamp64Milli(?, 'UTC'),
                                ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                e.eventId(), e.timestamp().toEpochMilli(), e.receivedAt().toEpochMilli(), e.configId(), e.policyId(),
                e.clientIp(), e.hostname(), e.path(), e.method(), e.statusCode(), e.userAgent(), e.rule().id(),
                e.rule().name(), e.rule().message(), e.rule().severity().name(), e.rule().category().name(),
                e.action().name(), e.geoLocation() == null ? null : e.geoLocation().country(),
                e.geoLocation() == null ? null : e.geoLocation().city(), e.requestSize(), e.responseSize(),
                enriched.attackType(), enriched.threatScore());
    }
}
