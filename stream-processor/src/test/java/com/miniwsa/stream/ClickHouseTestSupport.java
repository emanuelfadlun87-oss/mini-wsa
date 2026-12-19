package com.miniwsa.stream;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A ClickHouse container like the one in docker-compose.yml (same image, credentials and init script), and small
 * JDBC helpers to query it.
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

    public static Connection connect(GenericContainer<?> clickHouse) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(clickHouse), USER, PASSWORD);
    }

    /** Runs one statement that returns nothing, such as TRUNCATE. */
    public static void execute(GenericContainer<?> clickHouse, String sql) throws SQLException {
        try (Connection connection = connect(clickHouse); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Runs a query that returns one number, such as a count. */
    public static long queryLong(GenericContainer<?> clickHouse, String sql) throws SQLException {
        try (Connection connection = connect(clickHouse); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }
}
