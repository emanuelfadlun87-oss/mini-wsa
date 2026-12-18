package com.miniwsa.stream.enrichment;

import com.miniwsa.domain.enrichment.RepeatOffenderWindow;
import org.apache.spark.api.java.function.MapFunction;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.streaming.GroupStateTimeout;
import org.apache.spark.sql.streaming.OutputMode;

import java.time.Duration;

/**
 * The enrichment steps, from parsed events to enriched rows ({@link EnrichedEventSchema}).
 *
 * <ol>
 *   <li><b>Watermark</b> on the event timestamp: Spark tracks the highest timestamp seen and waits
 *       {@code watermarkDelay} for late events. The watermark is {@code max timestamp − delay}. Events older than
 *       it are dropped by the next steps, and state older than it is cleaned up.</li>
 *   <li><b>Dedup on eventId</b>, within the watermark: a retried event that arrives while its first copy is still
 *       within the delay is dropped. A later copy gets through, and ClickHouse's ReplacingMergeTree removes it.</li>
 *   <li><b>Group by clientIp</b> (a shuffle: each IP's events meet in one task) and score them with
 *       {@link ScoringFunction}, which keeps a {@link RepeatOffenderWindow} per IP as state.</li>
 * </ol>
 *
 * <p>Takes and returns Datasets, so tests can feed it any streaming source, not only Kafka.
 */
public final class EnrichmentPipeline {

    private EnrichmentPipeline() {
    }

    public static Dataset<Row> enrich(Dataset<Row> events, Duration watermarkDelay) {
        return events
                .withWatermark("timestamp", watermarkDelay.toMillis() + " milliseconds")
                .dropDuplicatesWithinWatermark("eventId")
                .groupByKey((MapFunction<Row, String>) row -> row.getAs("clientIp"), Encoders.STRING())
                .flatMapGroupsWithState(
                        new ScoringFunction(),
                        OutputMode.Append(),                                     // each event is output once
                        Encoders.javaSerialization(RepeatOffenderWindow.class),  // the state, per clientIp
                        Encoders.row(EnrichedEventSchema.SCHEMA),                // the output rows
                        GroupStateTimeout.EventTimeTimeout());                   // timeouts follow the watermark
    }
}
