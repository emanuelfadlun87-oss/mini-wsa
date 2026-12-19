package com.miniwsa.stream;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Settings from environment variables. The variables come in as a map, so a test doesn't have to change the real ones.
 */
class StreamProcessorConfigTest {

    @Test
    void defaultsAreForRunningOnYourMachine() {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(Map.of());

        assertThat(config).isEqualTo(new StreamProcessorConfig(
                "local[*]", "localhost:9092", "raw-events", "earliest", Duration.ofSeconds(1),
                Duration.ofMinutes(10), 6, "checkpoints/stream-processor",
                "jdbc:clickhouse://localhost:8123/mini_wsa", "mini_wsa", "mini_wsa"));
    }

    /** Every variable, with a value that isn't the default. PT5S is ISO-8601 for 5 seconds. */
    @Test
    void environmentVariablesOverrideTheDefaults() {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(Map.ofEntries(
                Map.entry("SPARK_MASTER", "local[2]"),
                Map.entry("KAFKA_BOOTSTRAP_SERVERS", "kafka:29092"),
                Map.entry("KAFKA_TOPIC", "other-topic"),
                Map.entry("KAFKA_STARTING_OFFSETS", "latest"),
                Map.entry("TRIGGER_INTERVAL", "PT5S"),
                Map.entry("WATERMARK_DELAY", "PT2M"),
                Map.entry("SHUFFLE_PARTITIONS", "3"),
                Map.entry("CHECKPOINT_DIR", "/checkpoints"),
                Map.entry("CLICKHOUSE_URL", "jdbc:clickhouse://clickhouse:8123/mini_wsa"),
                Map.entry("CLICKHOUSE_USER", "writer"),
                Map.entry("CLICKHOUSE_PASSWORD", "s3cret")));

        assertThat(config).isEqualTo(new StreamProcessorConfig(
                "local[2]", "kafka:29092", "other-topic", "latest", Duration.ofSeconds(5),
                Duration.ofMinutes(2), 3, "/checkpoints",
                "jdbc:clickhouse://clickhouse:8123/mini_wsa", "writer", "s3cret"));
    }

    /** The configuration is logged at startup, so the password must not be in its text. */
    @Test
    void toStringHidesThePassword() {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(Map.of("CLICKHOUSE_PASSWORD", "s3cret"));

        assertThat(config.toString()).doesNotContain("s3cret").contains("clickHousePassword=****")
                .contains("clickHouseUrl=jdbc:clickhouse://localhost:8123/mini_wsa");
    }
}
