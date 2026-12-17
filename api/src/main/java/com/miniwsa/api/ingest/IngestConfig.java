package com.miniwsa.api.ingest;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link IngestProperties} so Spring binds them from application.yml.
 */
@Configuration
@EnableConfigurationProperties(IngestProperties.class)
public class IngestConfig {
}
