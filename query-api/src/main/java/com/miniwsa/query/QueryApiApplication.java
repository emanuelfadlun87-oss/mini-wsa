package com.miniwsa.query;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The read side of Mini WSA: analytics over the enriched events in ClickHouse. It doesn't know Kafka; the ingest API
 * is a separate app, so each one scales, deploys and fails on its own.
 */
@SpringBootApplication
public class QueryApiApplication {

    /** Starts the embedded web server and creates every bean Spring finds in this package and the ones below it. */
    public static void main(String[] args) {
        SpringApplication.run(QueryApiApplication.class, args);
    }
}
