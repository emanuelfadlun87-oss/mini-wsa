package com.miniwsa.ingest;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link IngestProperties} so Spring binds them from application.yml.
 *
 * <p>A class of its own, so the web-layer tests can import only this and not the Kafka configuration.
 */
@Configuration
@EnableConfigurationProperties(IngestProperties.class)
public class IngestConfig {
}
