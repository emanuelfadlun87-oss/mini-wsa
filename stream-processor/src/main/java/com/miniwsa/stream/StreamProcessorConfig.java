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
 */
public record StreamProcessorConfig(String sparkMaster, String kafkaBootstrapServers, String topic,
                                    String startingOffsets, Duration triggerInterval, Duration watermarkDelay,
                                    int shufflePartitions) {

    public static StreamProcessorConfig fromEnvironment(Map<String, String> env) {
        return new StreamProcessorConfig(
                env.getOrDefault("SPARK_MASTER", "local[*]"),
                env.getOrDefault("KAFKA_BOOTSTRAP_SERVERS", "localhost:9092"),
                env.getOrDefault("KAFKA_TOPIC", "raw-events"),
                env.getOrDefault("KAFKA_STARTING_OFFSETS", "earliest"),
                Duration.parse(env.getOrDefault("TRIGGER_INTERVAL", "PT1S")),
                Duration.parse(env.getOrDefault("WATERMARK_DELAY", "PT10M")),
                Integer.parseInt(env.getOrDefault("SHUFFLE_PARTITIONS", "6")));
    }
}
