package com.miniwsa.ingest.publish;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka setup for publishing.
 *
 * <p>Our Kafka has automatic topic creation turned off, so the app declares the topic itself.
 * At startup, Spring's {@code KafkaAdmin} creates every {@link NewTopic} bean that doesn't exist yet
 * (and leaves existing topics alone). This keeps the partition count in code, not in a manual step.
 */
@Configuration
@EnableConfigurationProperties(PublishProperties.class)
public class KafkaConfig {

    @Bean
    public NewTopic rawEventsTopic(PublishProperties properties) {
        // The partitions are how the work is split: at most 6 consumers can read this topic in parallel.
        return TopicBuilder.name(properties.topic())
                .partitions(properties.partitions())
                .replicas(properties.replicas())
                .build();
    }
}
