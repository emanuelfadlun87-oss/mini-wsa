package com.miniwsa.query.stats;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;

import java.util.List;

/**
 * The aggregated statistics for a {@link StatsQuery}, as read from ClickHouse.
 *
 * <p>Lists are ordered by event count, largest first; ties by name, so the same query always gives the same order.
 * Averages are unrounded here: rounding is for the API response.
 *
 * @param totalEvents      events in the range
 * @param byCategory       events and average threat score per category (only categories that occur)
 * @param byAction         events per action (only actions that occur)
 * @param topAttackers     the client IPs with the most events, with their average threat score
 * @param topTargetedPaths the paths with the most events
 */
public record StatsSummary(long totalEvents, List<CategoryStats> byCategory, List<ActionCount> byAction,
                           List<AttackerStats> topAttackers, List<PathCount> topTargetedPaths) {

    /** One attack category: its number of events and their average threat score. */
    public record CategoryStats(Category category, long count, double avgThreatScore) {
    }

    /** How many events ended with this action. */
    public record ActionCount(Action action, long count) {
    }

    /** One attacker: its number of events and their average threat score. */
    public record AttackerStats(String clientIp, long count, double avgThreatScore) {
    }

    /** How many events hit this path. */
    public record PathCount(String path, long count) {
    }
}
