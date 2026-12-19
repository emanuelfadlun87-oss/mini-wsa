package com.miniwsa.domain.enrichment;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The recent event timestamps of <b>one</b> client IP, used to decide the repeat-offender bonus:
 * an event gets +15 if <b>more than 5</b> earlier events from the same IP fall within the
 * <b>10 minutes</b> before it.
 *
 * <p>Rules:
 * <ul>
 *   <li>The window for an event at time {@code t} is {@code [t − 10 min, t]}: an earlier event exactly
 *       10 minutes older still counts, and so does one with the same timestamp.</li>
 *   <li>The current event never counts itself ("more than 5 <i>exist</i>"), so with a steady burst the
 *       7th event is the first to get the bonus.</li>
 *   <li>Only events already recorded count. If a late event arrives after newer ones, those newer
 *       events are not in its window ({@code > t}), and their own scores are not recalculated.</li>
 * </ul>
 *
 * <p>The stream processor keeps one instance per IP as Spark state. It calls
 * {@link #checkAndRecord(Instant)} for each event in timestamp order, then {@link #evictBefore(Instant)}
 * so the state only holds timestamps that can still matter. The class is plain Java (no Spark) so these
 * rules are unit-tested on their own. {@link Serializable} lets Spark store it.
 *
 * <p>Not thread-safe: each IP's state is only used by one task at a time.
 */
public final class RepeatOffenderWindow implements Serializable {

    // The version of the saved format. Spark stores this class in its checkpoint; the fixed number lets a newer build read
    // what an older one saved, as long as the fields stay compatible.
    private static final long serialVersionUID = 1L;

    public static final Duration WINDOW = Duration.ofMinutes(10);

    /** The bonus applies when the count is <i>more than</i> this. */
    public static final int THRESHOLD = 5;

    /** Epoch milliseconds, always sorted ascending (oldest first). */
    private final ArrayList<Long> timestamps;

    public RepeatOffenderWindow() {
        this.timestamps = new ArrayList<>();
    }

    private RepeatOffenderWindow(List<Long> sortedMillis) {
        this.timestamps = new ArrayList<>(sortedMillis);
    }

    /** Rebuilds a window from saved timestamps (epoch milliseconds, in any order). */
    public static RepeatOffenderWindow of(List<Long> epochMillis) {
        Objects.requireNonNull(epochMillis, "epochMillis is required");
        List<Long> sorted = new ArrayList<>(epochMillis);
        Collections.sort(sorted);
        return new RepeatOffenderWindow(sorted);
    }

    /**
     * Decides whether an event at {@code timestamp} is a repeat offender, then records it.
     * Call it once per event, in timestamp order where possible.
     */
    public boolean checkAndRecord(Instant timestamp) {
        // The order matters: check first, record after. The other way round, the event would count itself.
        boolean repeatOffender = isRepeatOffender(timestamp);
        record(timestamp);
        return repeatOffender;
    }

    /** Whether more than {@link #THRESHOLD} recorded events fall in {@code [timestamp − WINDOW, timestamp]}. */
    public boolean isRepeatOffender(Instant timestamp) {
        return countInWindow(timestamp) > THRESHOLD;
    }

    /** How many recorded events fall in {@code [timestamp − WINDOW, timestamp]}. */
    public int countInWindow(Instant timestamp) {
        long t = Objects.requireNonNull(timestamp, "timestamp is required").toEpochMilli();
        long from = t - WINDOW.toMillis();
        // The list is sorted, so the events in the window are next to each other: subtract the two positions, no loop.
        // Example: times [1, 4, 6, 9] and window [4, 9] → positions 1 to 4 → 3 events.
        return firstIndexAfter(t) - firstIndexAtOrAfter(from);
    }

    /** Adds an event's timestamp, keeping the list sorted. */
    public void record(Instant timestamp) {
        long t = Objects.requireNonNull(timestamp, "timestamp is required").toEpochMilli();
        // Insert at the right place instead of at the end: a late event belongs before newer ones.
        timestamps.add(firstIndexAfter(t), t);
    }

    /**
     * Forgets timestamps older than {@code cutoff}. The stream processor passes "watermark − WINDOW":
     * no event it will still accept can have an older timestamp in its window.
     */
    public void evictBefore(Instant cutoff) {
        long c = Objects.requireNonNull(cutoff, "cutoff is required").toEpochMilli();
        // Everything before this position is too old. subList is a view, so clearing it removes those items from the list.
        timestamps.subList(0, firstIndexAtOrAfter(c)).clear();
    }

    public int size() {
        return timestamps.size();
    }

    public boolean isEmpty() {
        return timestamps.isEmpty();
    }

    /** The recorded timestamps (epoch milliseconds, oldest first), e.g. to save them as Spark state. */
    public List<Long> epochMillis() {
        return List.copyOf(timestamps);
    }

    // Binary searches over the sorted list: O(log n) per event, even for an IP in the middle of a burst.

    /** Index of the first timestamp {@code >= value} (or size() if none). */
    private int firstIndexAtOrAfter(long value) {
        // Classic binary search: the answer is always between low and high, and each step halves that range.
        int low = 0;
        int high = timestamps.size();
        while (low < high) {
            // >>> 1 divides by 2, and stays correct even if low + high overflows an int.
            int mid = (low + high) >>> 1;
            if (timestamps.get(mid) < value) {
                // mid is too small: the answer is to its right.
                low = mid + 1;
            } else {
                // mid fits, but an earlier one might too: keep looking to the left.
                high = mid;
            }
        }
        return low;
    }

    /** Index of the first timestamp {@code > value} (or size() if none). */
    private int firstIndexAfter(long value) {
        // For whole numbers, "> value" is the same as ">= value + 1". MAX_VALUE + 1 would overflow, so it's handled apart.
        return value == Long.MAX_VALUE ? timestamps.size() : firstIndexAtOrAfter(value + 1);
    }
}
