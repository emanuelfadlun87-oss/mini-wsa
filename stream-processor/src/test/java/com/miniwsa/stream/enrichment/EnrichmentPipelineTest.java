package com.miniwsa.stream.enrichment;

import com.miniwsa.stream.TestEvents;
import com.miniwsa.stream.source.RawEventSchema;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.StreamingQuery;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the real streaming pipeline (watermark, dedup, groupByKey, state) in micro-batches.
 *
 * <p>The source is a folder of JSON files instead of Kafka: each file dropped into it becomes the next micro-batch,
 * and {@code processAllAvailable()} waits until Spark has processed it. The sink is Spark's in-memory table.
 * Kafka and ClickHouse are covered by the end-to-end test.
 */
class EnrichmentPipelineTest {

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");
    private static final Duration WATERMARK_DELAY = Duration.ofMinutes(10);

    private static SparkSession spark;

    @TempDir
    Path tempDir;
    private Path input;
    private StreamingQuery query;
    private String table;

    @BeforeAll
    static void startSpark() {
        spark = TestEvents.localSpark();
    }

    @AfterAll
    static void stopSpark() {
        spark.stop();
    }

    /** Each test gets its own folder, checkpoint and output table, so nothing is left over from another one. */
    @BeforeEach
    void startQuery() throws Exception {
        input = Files.createDirectory(tempDir.resolve("input"));
        table = "enriched_" + UUID.randomUUID().toString().replace("-", "");
        query = EnrichmentPipeline
                .enrich(spark.readStream().schema(RawEventSchema.SCHEMA).json(input.toString()), WATERMARK_DELAY)
                .writeStream()
                .format("memory")
                .queryName(table)
                .option("checkpointLocation", tempDir.resolve("checkpoint").toString())
                .start();
    }

    @AfterEach
    void stopQuery() throws Exception {
        query.stop();
    }

    /** The window of an IP has to survive from one micro-batch to the next: 4 events, then 4 more. */
    @Test
    void scoresEachIpWithItsOwnWindowAcrossBatches() throws Exception {
        List<String> batch1 = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            batch1.add(TestEvents.json("a-" + i, "203.0.113.42", T0.plus(Duration.ofMinutes(i))));
        }
        batch1.add(TestEvents.json("b-0", "198.51.100.7", T0));
        nextBatch(batch1);

        // The window for 203.0.113.42 is in Spark's state now: 4 more events make 8 in 10 minutes.
        List<String> batch2 = new ArrayList<>();
        for (int i = 4; i < 8; i++) {
            batch2.add(TestEvents.json("a-" + i, "203.0.113.42", T0.plus(Duration.ofMinutes(i))));
        }
        batch2.add(TestEvents.json("b-1", "198.51.100.7", T0.plus(Duration.ofMinutes(1))));
        nextBatch(batch2);

        Map<String, Integer> scores = scoresByEventId();
        assertThat(scores).containsOnlyKeys("a-0", "a-1", "a-2", "a-3", "a-4", "a-5", "a-6", "a-7", "b-0", "b-1");
        assertThat(scores).containsEntry("a-5", 40).containsEntry("a-6", 55).containsEntry("a-7", 55);
        assertThat(scores).containsEntry("b-0", 40).containsEntry("b-1", 40);   // another IP, its own window
    }

    /** Spark remembers the event ids it has seen, so a retry is found in a later micro-batch too. */
    @Test
    void dropsDuplicatesInTheSameBatchAndInLaterBatches() throws Exception {
        String event = TestEvents.json("dup-1", "203.0.113.42", T0);
        nextBatch(List.of(event, event));
        nextBatch(List.of(event, TestEvents.json("other", "203.0.113.42", T0.plusSeconds(30))));

        assertThat(eventIds()).containsExactlyInAnyOrder("dup-1", "other");
    }

    /** The price of the watermark: what arrives too late is not stored at all. */
    @Test
    void dropsEventsOlderThanTheWatermark() throws Exception {
        // Batch 1 moves the watermark to T0 + 30 min − 10 min = T0 + 20 min.
        nextBatch(List.of(TestEvents.json("new", "203.0.113.42", T0.plus(Duration.ofMinutes(30)))));
        nextBatch(List.of(
                TestEvents.json("late-but-ok", "198.51.100.7", T0.plus(Duration.ofMinutes(25))),
                TestEvents.json("too-late", "198.51.100.7", T0.plus(Duration.ofMinutes(5)))));

        assertThat(eventIds()).containsExactlyInAnyOrder("new", "late-but-ok");
    }

    /** Writes one file atomically (Spark must not see a half-written file) and waits until it's processed. */
    private void nextBatch(List<String> messages) throws IOException {
        Path temp = Files.writeString(tempDir.resolve(UUID.randomUUID() + ".tmp"), String.join("\n", messages));
        Files.move(temp, input.resolve(UUID.randomUUID() + ".json"), StandardCopyOption.ATOMIC_MOVE);
        query.processAllAvailable();
    }

    /** Everything the query has written so far. */
    private List<Row> output() {
        return spark.table(table).collectAsList();
    }

    private List<String> eventIds() {
        return output().stream().map(row -> row.<String>getAs("event_id")).toList();
    }

    private Map<String, Integer> scoresByEventId() {
        return output().stream().collect(Collectors.toMap(
                row -> row.<String>getAs("event_id"), row -> row.<Integer>getAs("threat_score")));
    }
}
