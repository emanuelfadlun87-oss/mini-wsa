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
 * ({@link EnrichmentPipeline}) → ClickHouse ({@link ClickHouseWriter}).
 *
 * <p>The checkpoint directory holds the Kafka offsets of every batch and the per-IP state. After a restart, the
 * job continues from there: it doesn't reread the whole topic, and repeat-offender windows aren't lost.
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

        spark.streams().addListener(new ProgressLogger());

        StreamingQuery query = enriched
                .writeStream()
                .foreachBatch(new ClickHouseWriter(
                        config.clickHouseUrl(), config.clickHouseUser(), config.clickHousePassword()))
                .option("checkpointLocation", config.checkpointDir())
                .trigger(Trigger.ProcessingTime(config.triggerInterval().toMillis()))
                .start();

        query.awaitTermination();
    }
}
