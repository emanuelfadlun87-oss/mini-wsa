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
 *   <li><b>Dedup on eventId</b>: a retried event is dropped while Spark still remembers its eventId. A copy that
 *       arrives later has the same old timestamp, so it's older than the watermark and dropped as a late event.</li>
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
                // Must come before the steps that use it. Example: newest event 14:30, delay 10 min → watermark 14:20.
                .withWatermark("timestamp", watermarkDelay.toMillis() + " milliseconds")
                // Before scoring, so a retried event doesn't count twice towards the repeat-offender bonus.
                .dropDuplicatesWithinWatermark("eventId")
                // All the events of one IP go to the same task, together with that IP's state.
                .groupByKey((MapFunction<Row, String>) row -> row.getAs("clientIp"), Encoders.STRING())
                .flatMapGroupsWithState(
                        new ScoringFunction(),
                        OutputMode.Append(),                                     // each event is output once
                        Encoders.javaSerialization(RepeatOffenderWindow.class),  // the state, per clientIp
                        Encoders.row(EnrichedEventSchema.SCHEMA),                // the output rows
                        GroupStateTimeout.EventTimeTimeout());                   // timeouts follow the watermark
    }
}
