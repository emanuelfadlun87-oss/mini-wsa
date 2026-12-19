package com.miniwsa.ingest.publish;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Where and how ingested events are published, read from {@code mini-wsa.kafka.*} in application.yml.
 * The producer itself (brokers, acks, idempotence) is configured under {@code spring.kafka.*}.
 *
 * @param topic       topic for raw events
 * @param partitions  partitions to create the topic with; events are spread over them by clientIp
 * @param replicas    replication factor; 1 for the single-node Kafka in docker compose
 * @param sendTimeout how long to wait for Kafka to acknowledge a batch before giving up (503)
 */
@ConfigurationProperties("mini-wsa.kafka")
public record PublishProperties(
        @DefaultValue("raw-events") String topic,
        // In a consumer group, each partition is read by one consumer, so this also limits the parallelism.
        @DefaultValue("6") int partitions,
        @DefaultValue("1") int replicas,
        @DefaultValue("15s") Duration sendTimeout) {
}
