package com.miniwsa.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ingest settings, read from {@code mini-wsa.ingest.*} in application.yml.
 *
 * @param batchPolicy  what to do with a partly valid batch
 * @param maxBatchSize the most events one request may carry; larger requests get 413
 */
@ConfigurationProperties("mini-wsa.ingest")
public record IngestProperties(
        // Used when application.yml (or an environment variable) doesn't set the value.
        @DefaultValue("ALL_OR_NOTHING") BatchPolicy batchPolicy,
        @DefaultValue("1000") int maxBatchSize) {
}
