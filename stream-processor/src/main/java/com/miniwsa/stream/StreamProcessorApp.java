package com.miniwsa.stream;

import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.StreamingQuery;
import org.apache.spark.sql.streaming.Trigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The stream processor: a Spark Structured Streaming job that reads raw events from Kafka.
 *
 * <p>Spark runs the query as a series of micro-batches: every {@code triggerInterval} it reads the Kafka records
 * that arrived since the last batch, from all partitions, and processes them together.
 *
 * <p>Pipeline: Kafka → parse JSON ({@link RawEventParser}) → watermark, dedup and per-IP scoring
 * ({@link EnrichmentPipeline}) → console. Writing to ClickHouse comes next.
 */
public final class StreamProcessorApp {

    private static final Logger log = LoggerFactory.getLogger(StreamProcessorApp.class);

    private StreamProcessorApp() {
    }

    public static void main(String[] args) throws Exception {
        StreamProcessorConfig config = StreamProcessorConfig.fromEnvironment(System.getenv());
        log.info("Starting stream processor: {}", config);

        SparkSession spark = SparkSession.builder()
                .appName("mini-wsa-stream-processor")
                .master(config.sparkMaster())
                // Timestamps are shown and converted in UTC, whatever the machine's time zone.
                .config("spark.sql.session.timeZone", "UTC")
                // The default (200) is meant for big clusters; each partition also holds its share of the state.
                .config("spark.sql.shuffle.partitions", config.shufflePartitions())
                .getOrCreate();

        Dataset<Row> kafkaRecords = spark.readStream()
                .format("kafka")
                .option("kafka.bootstrap.servers", config.kafkaBootstrapServers())
                .option("subscribe", config.topic())
                .option("startingOffsets", config.startingOffsets())
                .load();

        Dataset<Row> events = RawEventParser.parse(kafkaRecords);
        Dataset<Row> enriched = EnrichmentPipeline.enrich(events, config.watermarkDelay());

        StreamingQuery query = enriched
                .writeStream()
                .format("console")
                .option("truncate", false)
                .trigger(Trigger.ProcessingTime(config.triggerInterval().toMillis()))
                .start();

        query.awaitTermination();
    }
}
