package com.miniwsa.ingest;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The write side of Mini WSA: validates incoming events and publishes them to Kafka. It doesn't know ClickHouse; the
 * query API is a separate app, so each one scales, deploys and fails on its own.
 */
@SpringBootApplication
public class IngestApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(IngestApiApplication.class, args);
    }
}
