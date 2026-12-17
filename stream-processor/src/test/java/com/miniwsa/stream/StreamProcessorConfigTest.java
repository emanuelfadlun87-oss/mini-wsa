package com.miniwsa.stream;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamProcessorConfigTest {

    @Test
    void defaultsAreForRunningOnYourMachine() {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(Map.of());

        assertThat(config).isEqualTo(new StreamProcessorConfig(
                "local[*]", "localhost:9092", "raw-events", "earliest", Duration.ofSeconds(1),
                Duration.ofMinutes(10), 6));
    }

    @Test
    void environmentVariablesOverrideTheDefaults() {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(Map.of(
                "SPARK_MASTER", "local[2]",
                "KAFKA_BOOTSTRAP_SERVERS", "kafka:29092",
                "KAFKA_TOPIC", "other-topic",
                "KAFKA_STARTING_OFFSETS", "latest",
                "TRIGGER_INTERVAL", "PT5S",
                "WATERMARK_DELAY", "PT2M",
                "SHUFFLE_PARTITIONS", "3"));

        assertThat(config).isEqualTo(new StreamProcessorConfig(
                "local[2]", "kafka:29092", "other-topic", "latest", Duration.ofSeconds(5),
                Duration.ofMinutes(2), 3));
    }
}
