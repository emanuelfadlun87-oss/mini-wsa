package com.miniwsa.query.stats.dto;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.query.stats.StatsQuery;
import com.miniwsa.query.stats.StatsSummary;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The JSON of {@code GET /v1/stats/summary}, shaped like the assignment's example.
 *
 * <p>{@code byCategory} and {@code byAction} are JSON objects keyed by the enum name. They're
 * {@link LinkedHashMap}s, so the keys keep the repository's order: largest count first. Averages are rounded to one
 * decimal here, because that's presentation; the repository returns them exact.
 *
 * @param configId the configuration asked for, or {@code null} when the stats cover all configurations
 */
public record StatsSummaryResponse(Long configId, TimeRange timeRange, long totalEvents,
                                   Map<Category, CategoryStats> byCategory, Map<Action, Long> byAction,
                                   List<AttackerStats> topAttackers, List<PathCount> topTargetedPaths) {

    /** {@code from} inclusive, {@code to} exclusive; written as ISO-8601 in UTC, e.g. "2026-05-20T14:00:00Z". */
    public record TimeRange(Instant from, Instant to) {
    }

    public record CategoryStats(long count, double avgThreatScore) {
    }

    public record AttackerStats(String clientIp, long count, double avgThreatScore) {
    }

    public record PathCount(String path, long count) {
    }

    public static StatsSummaryResponse of(StatsQuery query, StatsSummary summary) {
        Map<Category, CategoryStats> byCategory = new LinkedHashMap<>();
        summary.byCategory().forEach(c ->
                byCategory.put(c.category(), new CategoryStats(c.count(), oneDecimal(c.avgThreatScore()))));

        Map<Action, Long> byAction = new LinkedHashMap<>();
        summary.byAction().forEach(a -> byAction.put(a.action(), a.count()));

        return new StatsSummaryResponse(
                query.configId(),
                new TimeRange(query.from(), query.to()),
                summary.totalEvents(),
                byCategory,
                byAction,
                summary.topAttackers().stream()
                        .map(a -> new AttackerStats(a.clientIp(), a.count(), oneDecimal(a.avgThreatScore())))
                        .toList(),
                summary.topTargetedPaths().stream()
                        .map(p -> new PathCount(p.path(), p.count()))
                        .toList());
    }

    /**
     * 72.25 → 72.3: half-up, the rounding people expect. {@code BigDecimal.valueOf} starts from the number as it's
     * printed, so 72.35 gives 72.4; as a binary fraction it's slightly below 72.35, and
     * {@code new BigDecimal(72.35)} would give 72.3.
     */
    static double oneDecimal(double value) {
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }
}
