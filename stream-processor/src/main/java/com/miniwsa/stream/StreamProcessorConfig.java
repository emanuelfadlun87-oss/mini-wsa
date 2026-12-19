package com.miniwsa.stream;

import java.time.Duration;
import java.util.Map;

/**
 * Settings of the stream processor, read from environment variables, with defaults for running it on your machine
 * against {@code docker compose}. In a container, compose sets them (e.g. {@code KAFKA_BOOTSTRAP_SERVERS=kafka:29092}).
 *
 * <p>Plain environment variables instead of a framework: the job is a small standalone program, and Spring isn't
 * on its classpath.
 *
 * @param sparkMaster           where Spark runs: {@code local[*]} uses every core of this machine
 * @param kafkaBootstrapServers Kafka address
 * @param topic                 topic to read
 * @param startingOffsets       where to start when there's no checkpoint yet: {@code earliest} or {@code latest}
 * @param triggerInterval       how often a micro-batch starts
 * @param watermarkDelay        how long to wait for late events; older ones are dropped
 * @param shufflePartitions     partitions after the shuffle by clientIp, each with its share of the state.
 *                              Fixed once a checkpoint exists: changing it needs a new checkpoint
 * @param checkpointDir         where Spark keeps the Kafka offsets and the per-IP state between batches and restarts
 * @param clickHouseUrl         JDBC URL of the ClickHouse database
 * @param clickHouseUser        ClickHouse user
 * @param clickHousePassword    ClickHouse password (never logged)
 */
public record StreamProcessorConfig(String sparkMaster, String kafkaBootstrapServers, String topic,
                                    String startingOffsets, Duration triggerInterval, Duration watermarkDelay,
                                    int shufflePartitions, String checkpointDir, String clickHouseUrl,
                                    String clickHouseUser, String clickHousePassword) {

    /** Takes the variables as a map instead of reading them itself, so a test can pass its own. */
    public static StreamProcessorConfig fromEnvironment(Map<String, String> env) {
        return new StreamProcessorConfig(
                env.getOrDefault("SPARK_MASTER", "local[*]"),
                env.getOrDefault("KAFKA_BOOTSTRAP_SERVERS", "localhost:9092"),
                env.getOrDefault("KAFKA_TOPIC", "raw-events"),
                env.getOrDefault("KAFKA_STARTING_OFFSETS", "earliest"),
                // Java's ISO-8601 durations: PT1S = 1 second, PT10M = 10 minutes.
                Duration.parse(env.getOrDefault("TRIGGER_INTERVAL", "PT1S")),
                Duration.parse(env.getOrDefault("WATERMARK_DELAY", "PT10M")),
                Integer.parseInt(env.getOrDefault("SHUFFLE_PARTITIONS", "6")),
                env.getOrDefault("CHECKPOINT_DIR", "checkpoints/stream-processor"),
                env.getOrDefault("CLICKHOUSE_URL", "jdbc:clickhouse://localhost:8123/mini_wsa"),
                env.getOrDefault("CLICKHOUSE_USER", "mini_wsa"),
                env.getOrDefault("CLICKHOUSE_PASSWORD", "mini_wsa"));
    }

    /** The record's default toString would print the password; the app logs this at startup. */
    @Override
    public String toString() {
        return "StreamProcessorConfig[sparkMaster=%s, kafkaBootstrapServers=%s, topic=%s, startingOffsets=%s, "
                .formatted(sparkMaster, kafkaBootstrapServers, topic, startingOffsets)
                + "triggerInterval=%s, watermarkDelay=%s, shufflePartitions=%d, checkpointDir=%s, clickHouseUrl=%s, "
                .formatted(triggerInterval, watermarkDelay, shufflePartitions, checkpointDir, clickHouseUrl)
                + "clickHouseUser=%s, clickHousePassword=****]".formatted(clickHouseUser);
    }
}
