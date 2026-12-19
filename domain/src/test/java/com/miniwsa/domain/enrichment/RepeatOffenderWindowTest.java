package com.miniwsa.domain.enrichment;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The repeat-offender rule for one IP: more than 5 events in the 10 minutes before this one.
 *
 * <p>Plain Java, without Spark: every edge of the window is tested here in milliseconds. {@code ScoringFunctionTest}
 * checks that Spark calls it correctly.
 */
class RepeatOffenderWindowTest {

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    /** Times relative to {@link #T0}, so a test reads as "minute 3" instead of a full timestamp. */
    private static Instant at(Duration offset) {
        return T0.plus(offset);
    }

    private static Instant minutes(long m) {
        return at(Duration.ofMinutes(m));
    }

    /** Feeds the timestamps in order and returns which ones got the bonus. */
    private static List<Boolean> feed(RepeatOffenderWindow window, Instant... timestamps) {
        List<Boolean> results = new ArrayList<>();
        for (Instant t : timestamps) {
            results.add(window.checkAndRecord(t));
        }
        return results;
    }

    /**
     * The main rule. An event doesn't count itself, so the 6th has only 5 before it and the 7th is the first with 6.
     */
    @Test
    void seventhEventInTheWindowIsTheFirstRepeatOffender() {
        var results = feed(new RepeatOffenderWindow(),
                minutes(0), minutes(1), minutes(2), minutes(3), minutes(4), minutes(5), minutes(6), minutes(7));

        // events 1–6 see 0–5 earlier events (not "more than 5"); events 7 and 8 see 6 and 7
        assertThat(results).containsExactly(false, false, false, false, false, false, true, true);
    }

    /** The edge of the window is included. */
    @Test
    void anEventExactlyTenMinutesOlderStillCounts() {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(0), minutes(1), minutes(2), minutes(3), minutes(4), minutes(5));

        // window for 14:10:00 is [14:00:00, 14:10:00], so all 6 count
        assertThat(window.countInWindow(minutes(10))).isEqualTo(6);
        assertThat(window.isRepeatOffender(minutes(10))).isTrue();
    }

    @Test
    void anEventMoreThanTenMinutesOlderDoesNotCount() {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(0), minutes(1), minutes(2), minutes(3), minutes(4), minutes(5));

        // one millisecond later, the event at 14:00:00 falls out: only 5 remain
        Instant justAfter = minutes(10).plusMillis(1);
        assertThat(window.countInWindow(justAfter)).isEqualTo(5);
        assertThat(window.isRepeatOffender(justAfter)).isFalse();
    }

    /** A burst can share one millisecond: the events already recorded count, whatever their order. */
    @Test
    void eventsWithTheSameTimestampCountForEachOther() {
        var results = feed(new RepeatOffenderWindow(),
                T0, T0, T0, T0, T0, T0, T0);

        assertThat(results).containsExactly(false, false, false, false, false, false, true);
    }

    @Test
    void slowTrafficNeverBecomesARepeatOffender() {
        var window = new RepeatOffenderWindow();

        // one event every 2 minutes: at most 5 earlier ones are ever within 10 minutes
        for (int i = 0; i < 30; i++) {
            assertThat(window.checkAndRecord(minutes(2L * i))).as("event %d", i).isFalse();
        }
    }

    @Test
    void laterEventsDoNotCountForALateEarlierEvent() {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(5), minutes(6), minutes(7), minutes(8), minutes(9), minutes(10));

        // a late event from 14:01 arrives: the six events after it aren't in its window [13:51, 14:01]
        assertThat(window.checkAndRecord(minutes(1))).isFalse();
        // but it is recorded, and counts for events after it
        assertThat(window.countInWindow(minutes(10))).isEqualTo(7);
    }

    /** Eviction keeps the state small: timestamps too old to matter are removed, the one exactly at the limit stays. */
    @Test
    void evictBeforeDropsOnlyOlderTimestamps() {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(0), minutes(5), minutes(10), minutes(15));

        window.evictBefore(minutes(10));

        assertThat(window.epochMillis()).containsExactly(minutes(10).toEpochMilli(), minutes(15).toEpochMilli());
    }

    /** Spark then removes the state of this IP completely. */
    @Test
    void evictingEverythingLeavesAnEmptyWindow() {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(0), minutes(1));

        window.evictBefore(minutes(60));

        assertThat(window.isEmpty()).isTrue();
    }

    /** The window needs sorted timestamps to count fast, so it sorts what it's given. */
    @Test
    void canBeRebuiltFromSavedTimestampsInAnyOrder() {
        List<Long> saved = List.of(minutes(3), minutes(0), minutes(2), minutes(5), minutes(1), minutes(4))
                .stream().map(Instant::toEpochMilli).toList();

        var window = RepeatOffenderWindow.of(saved);

        assertThat(window.epochMillis()).isSorted().hasSize(6);
        assertThat(window.isRepeatOffender(minutes(6))).isTrue();
    }

    /** Spark saves the window as bytes between micro-batches and in the checkpoint. Writes it and reads it back. */
    @Test
    void survivesJavaSerialization() throws Exception {
        var window = new RepeatOffenderWindow();
        feed(window, minutes(0), minutes(1), minutes(2));

        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(window);
        }
        RepeatOffenderWindow copy;
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            copy = (RepeatOffenderWindow) in.readObject();
        }

        assertThat(copy.epochMillis()).isEqualTo(window.epochMillis());
    }

    @Test
    void handlesALargeBurst() {
        var window = new RepeatOffenderWindow();

        // 10,000 events in one second (a flood from one IP): fast, and all but the first 6 get the bonus
        long bonuses = 0;
        for (int i = 0; i < 10_000; i++) {
            if (window.checkAndRecord(T0.plusNanos(i * 100_000L))) {
                bonuses++;
            }
        }
        assertThat(bonuses).isEqualTo(10_000 - 6);
    }
}
