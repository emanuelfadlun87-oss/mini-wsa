package com.miniwsa.query;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The read side of Mini WSA: analytics over the enriched events in ClickHouse. It doesn't know Kafka; the ingest API
 * is a separate app, so each one scales, deploys and fails on its own.
 */
@SpringBootApplication
public class QueryApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(QueryApiApplication.class, args);
    }
}
