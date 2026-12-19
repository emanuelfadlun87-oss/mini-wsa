package com.miniwsa.stream.enrichment;

import com.miniwsa.stream.source.RawEventParser;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import com.miniwsa.domain.enrichment.RepeatOffenderWindow;
import org.apache.spark.api.java.function.FlatMapGroupsWithStateFunction;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.streaming.GroupState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Scores one client IP's events of a micro-batch, keeping the IP's recent timestamps as Spark state.
 *
 * <p>Spark calls {@link #call} once per clientIp that has events in the batch (or whose state timed out), with
 * those events and the IP's saved {@link RepeatOffenderWindow}. This is where Spark meets the domain rules:
 * the window answers "is this a repeat offender?", and {@link EnrichedEvent#enrich} adds the attack type and
 * threat score.
 *
 * <p>State lifecycle:
 * <ul>
 *   <li>Created on the IP's first event, updated in every batch with events, saved with {@code state.update}.</li>
 *   <li>Timestamps older than {@code watermark − 10 min} are evicted: Spark drops events older than the
 *       watermark, so a future event can never look back further than that.</li>
 *   <li>A timeout is set at {@code newest timestamp + 10 min}. Once the watermark passes it, every timestamp
 *       would be evicted anyway, so the state is removed: IPs that stop sending don't stay in memory.</li>
 * </ul>
 *
 * <p>Serializable (through Spark's function interface): Spark creates it on the driver and ships it to the
 * executors, so it holds no fields.
 */
public final class ScoringFunction implements FlatMapGroupsWithStateFunction<String, Row, RepeatOffenderWindow, Row> {

    private static final Logger log = LoggerFactory.getLogger(ScoringFunction.class);

    /** Oldest first; same-timestamp events in a fixed order, so a reprocessed batch gives the same scores. */
    private static final Comparator<SecurityEvent> EVENT_TIME_ORDER =
            Comparator.comparing(SecurityEvent::timestamp).thenComparing(SecurityEvent::eventId);

    @Override
    public Iterator<Row> call(String clientIp, Iterator<Row> rows, GroupState<RepeatOffenderWindow> state) {
        if (state.hasTimedOut()) {
            // Called without events: the watermark passed the timeout, nothing in the window can count any more.
            state.remove();
            return Collections.emptyIterator();
        }

        // 1. What we remember about this IP from earlier batches, or an empty window if we've never seen it.
        RepeatOffenderWindow window = state.exists() ? state.get() : new RepeatOffenderWindow();

        // 2. This batch's events, oldest first.
        // The shuffle by clientIp doesn't keep Kafka's order, so sort by event time before counting.
        List<SecurityEvent> events = toEvents(clientIp, rows);
        events.sort(EVENT_TIME_ORDER);

        // 3. Score them one by one. The window grows as we go, so each event also counts the earlier ones of this batch.
        List<Row> enriched = new ArrayList<>(events.size());
        for (SecurityEvent event : events) {
            boolean repeatOffender = window.checkAndRecord(event.timestamp());
            enriched.add(EnrichedEventSchema.toRow(EnrichedEvent.enrich(event, repeatOffender)));
        }

        // 4. Forget what can't matter any more, and save the rest for the next batch.
        Instant watermark = Instant.ofEpochMilli(state.getCurrentWatermarkMs());
        window.evictBefore(watermark.minus(RepeatOffenderWindow.WINDOW));
        if (window.isEmpty()) {
            state.remove();
        } else {
            state.update(window);
            List<Long> timestamps = window.epochMillis();
            // Example: newest event 14:00 → once the watermark passes 14:10, Spark calls us again with hasTimedOut().
            long newest = timestamps.getLast();
            state.setTimeoutTimestamp(newest + RepeatOffenderWindow.WINDOW.toMillis());
        }
        return enriched.iterator();
    }

    /**
     * Converts the rows to domain records. A row that isn't a valid event is logged and skipped: the API validates
     * events before publishing, and one bad message must not stop the whole pipeline.
     */
    private static List<SecurityEvent> toEvents(String clientIp, Iterator<Row> rows) {
        List<SecurityEvent> events = new ArrayList<>();
        while (rows.hasNext()) {
            Row row = rows.next();
            try {
                events.add(RawEventParser.toSecurityEvent(row));
            } catch (IllegalArgumentException | NullPointerException e) {
                log.warn("Skipping invalid event {} from {}: {}", row.getAs("eventId"), clientIp, e.getMessage());
            }
        }
        return events;
    }
}
