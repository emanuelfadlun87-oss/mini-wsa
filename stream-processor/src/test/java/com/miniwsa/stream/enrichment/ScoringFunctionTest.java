package com.miniwsa.stream.enrichment;

import com.miniwsa.stream.source.RawEventParser;
import com.miniwsa.stream.TestEvents;
import com.miniwsa.domain.enrichment.RepeatOffenderWindow;
import org.apache.spark.api.java.Optional;
import org.apache.spark.sql.Encoders;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.GroupStateTimeout;
import org.apache.spark.sql.streaming.TestGroupState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Calls the function directly, the way Spark does once per clientIp, using Spark's {@link TestGroupState}
 * in place of the real state store (its {@code Optional} is Spark's own, not java.util's).
 * Input rows come from the real parser.
 */
class ScoringFunctionTest {

    private static final String IP = "203.0.113.42";
    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");
    private static final long WINDOW_MS = RepeatOffenderWindow.WINDOW.toMillis();

    private static SparkSession spark;
    private final ScoringFunction function = new ScoringFunction();

    @BeforeAll
    static void startSpark() {
        spark = TestEvents.localSpark();
    }

    @AfterAll
    static void stopSpark() {
        spark.stop();
    }

    /** HIGH + ALERT = 40, and 55 with the bonus. */
    @Test
    void seventhEventInTenMinutesIsTheFirstRepeatOffender() {
        TestGroupState<RepeatOffenderWindow> state = newState(0);

        List<Row> output = call(state, events(7, T0, Duration.ofMinutes(1)));

        assertThat(scores(output)).containsExactly(40, 40, 40, 40, 40, 40, 55);
    }

    @Test
    void sortsEventsByTimestampBeforeCounting() {
        // The shuffle doesn't keep the order: the newest event arrives first.
        List<String> events = new ArrayList<>(events(7, T0, Duration.ofMinutes(1)));
        events.add(0, events.remove(6));

        List<Row> output = call(newState(0), events);

        assertThat(output).extracting(row -> row.<String>getAs("event_id"))
                .containsExactly("evt-0", "evt-1", "evt-2", "evt-3", "evt-4", "evt-5", "evt-6");
        assertThat(scores(output)).containsExactly(40, 40, 40, 40, 40, 40, 55);
    }

    /** Six events in one batch and the seventh in the next: it only gets the bonus if the state was kept. */
    @Test
    void stateCarriesTheWindowToTheNextBatch() {
        TestGroupState<RepeatOffenderWindow> state = newState(0);
        call(state, events(6, T0, Duration.ofMinutes(1)));

        assertThat(state.isUpdated()).isTrue();
        assertThat(state.get().size()).isEqualTo(6);

        // Next batch: Spark hands the saved window back.
        TestGroupState<RepeatOffenderWindow> nextBatch = TestGroupState.create(
                Optional.of(state.get()), GroupStateTimeout.EventTimeTimeout(), 0L, Optional.<Object>of(0L), false);
        List<Row> output = call(nextBatch, List.of(TestEvents.json("evt-6", IP, T0.plus(Duration.ofMinutes(6)))));

        assertThat(scores(output)).containsExactly(55);
    }

    /** Without a timeout, Spark would keep a window for every IP it has ever seen. */
    @Test
    void setsTheTimeoutTenMinutesAfterTheNewestEvent() {
        TestGroupState<RepeatOffenderWindow> state = newState(0);

        call(state, events(3, T0, Duration.ofMinutes(1)));

        long newest = T0.plus(Duration.ofMinutes(2)).toEpochMilli();
        assertThat(state.getTimeoutTimestampMs().get()).isEqualTo(newest + WINDOW_MS);
    }

    @Test
    void evictsTimestampsThatNoFutureEventCanCount() {
        // Watermark at T0 + 15 min: no event older than that can arrive, so nothing before T0 + 5 min can count.
        long watermark = T0.plus(Duration.ofMinutes(15)).toEpochMilli();
        RepeatOffenderWindow window = RepeatOffenderWindow.of(List.of(
                T0.toEpochMilli(), T0.plus(Duration.ofMinutes(6)).toEpochMilli()));
        TestGroupState<RepeatOffenderWindow> state = TestGroupState.create(
                Optional.of(window), GroupStateTimeout.EventTimeTimeout(), 0L, Optional.<Object>of(watermark), false);

        call(state, List.of(TestEvents.json("evt-new", IP, T0.plus(Duration.ofMinutes(16)))));

        assertThat(state.get().epochMillis()).containsExactly(
                T0.plus(Duration.ofMinutes(6)).toEpochMilli(), T0.plus(Duration.ofMinutes(16)).toEpochMilli());
    }

    /** On a timeout Spark calls the function without events, only to clean up. */
    @Test
    void timedOutStateIsRemoved() {
        RepeatOffenderWindow window = RepeatOffenderWindow.of(List.of(T0.toEpochMilli()));
        TestGroupState<RepeatOffenderWindow> state = TestGroupState.create(
                Optional.of(window), GroupStateTimeout.EventTimeTimeout(), 0L,
                Optional.<Object>of(T0.toEpochMilli() + WINDOW_MS + 1), true);

        List<Row> output = call(state, List.of());

        assertThat(output).isEmpty();
        assertThat(state.isRemoved()).isTrue();
    }

    /** The API doesn't let this through, but one bad message must never stop the whole stream. */
    @Test
    void skipsInvalidEventsAndScoresTheRest() {
        String unknownAction = TestEvents.json("evt-bad", IP, T0, "HIGH", "BLOCK", "/");
        String valid = TestEvents.json("evt-ok", IP, T0);

        List<Row> output = call(newState(0), List.of(unknownAction, valid));

        assertThat(output).extracting(row -> row.<String>getAs("event_id")).containsExactly("evt-ok");
    }

    @Test
    void addsAttackTypeAndFullScore() {
        String critical = TestEvents.json("evt-1", IP, T0, "CRITICAL", "DENY", "/admin/users");

        Row row = call(newState(0), List.of(critical)).getFirst();

        assertThat(row.<String>getAs("attack_type")).isEqualTo("Cross-Site Scripting");
        assertThat(row.<Integer>getAs("threat_score")).isEqualTo(75);   // 40 + 20 + 15
    }

    /** An IP never seen before. The last argument says that the state hasn't timed out. */
    private static TestGroupState<RepeatOffenderWindow> newState(long watermarkMs) {
        return TestGroupState.create(
                Optional.empty(), GroupStateTimeout.EventTimeTimeout(), 0L, Optional.<Object>of(watermarkMs), false);
    }

    /** {@code count} events from one IP, {@code step} apart. */
    private static List<String> events(int count, Instant start, Duration step) {
        List<String> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(TestEvents.json("evt-" + i, IP, start.plus(step.multipliedBy(i))));
        }
        return events;
    }

    /** Parses the messages with the real parser, then calls the function like Spark would. */
    private List<Row> call(TestGroupState<RepeatOffenderWindow> state, List<String> messages) {
        List<Row> parsed = messages.isEmpty() ? List.of() : RawEventParser.parse(spark
                        .createDataset(messages, Encoders.STRING())
                        .selectExpr("CAST(value AS BINARY) AS value"))
                .collectAsList();
        Iterator<Row> output = function.call(IP, parsed.iterator(), state);
        List<Row> rows = new ArrayList<>();
        output.forEachRemaining(row -> rows.add(withSchema(row)));
        return rows;
    }

    /** The function's rows have no schema attached (Spark adds it); attach it so the test can read by name. */
    private static Row withSchema(Row row) {
        return new org.apache.spark.sql.catalyst.expressions.GenericRowWithSchema(
                scala.jdk.javaapi.CollectionConverters.asJava(row.toSeq()).toArray(), EnrichedEventSchema.SCHEMA);
    }

    private static List<Integer> scores(List<Row> rows) {
        return rows.stream().map(row -> row.<Integer>getAs("threat_score")).toList();
    }
}
