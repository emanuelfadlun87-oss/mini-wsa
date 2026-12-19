package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;

import java.util.Objects;

/**
 * Computes an event's threat score, an integer from 0 to 100:
 *
 * <ul>
 *   <li><b>Severity:</b> CRITICAL 40, HIGH 30, MEDIUM 20, LOW 10</li>
 *   <li><b>Action:</b> DENY +20, ALERT +10, MONITOR +0</li>
 *   <li><b>Sensitive path:</b> +15 if the path contains {@code /admin} or {@code /login} (once, even if both)</li>
 *   <li><b>Repeat offender:</b> +15 if the client IP sent more than 5 events in the previous 10 minutes</li>
 *   <li>Capped at 100.</li>
 * </ul>
 *
 * <p>Whether the IP is a repeat offender depends on other events, so the caller works it out (the stream
 * processor keeps that state per IP) and passes it in. That keeps this class a pure function: same input,
 * same score, easy to test and safe on any thread.
 *
 * <p>The path check is a literal, case-sensitive substring match: {@code /administrator} counts,
 * {@code /Admin} doesn't. The status code doesn't affect the score.
 */
public final class ThreatScorer {

    static final int SENSITIVE_PATH_POINTS = 15;
    static final int REPEAT_OFFENDER_POINTS = 15;
    static final int MAX_SCORE = 100;

    private ThreatScorer() {
    }

    public static int score(SecurityEvent event, boolean repeatOffender) {
        Objects.requireNonNull(event, "event is required");
        // Four independent parts, added up. Example: CRITICAL (40) + DENY (20) + /login (15) + repeat offender (15) = 90.
        int score = severityPoints(event.rule().severity())
                + actionPoints(event.action())
                + (isSensitivePath(event.path()) ? SENSITIVE_PATH_POINTS : 0)
                + (repeatOffender ? REPEAT_OFFENDER_POINTS : 0);
        return capped(score);
    }

    static int severityPoints(Severity severity) {
        // No default: if a severity is added to the enum, this stops compiling until it gets its points.
        return switch (severity) {
            case CRITICAL -> 40;
            case HIGH -> 30;
            case MEDIUM -> 20;
            case LOW -> 10;
        };
    }

    static int actionPoints(Action action) {
        return switch (action) {
            case DENY -> 20;
            case ALERT -> 10;
            case MONITOR -> 0;
        };
    }

    static boolean isSensitivePath(String path) {
        // One condition with ||, so a path with both, such as /admin/login, gets the 15 points once.
        return path.contains("/admin") || path.contains("/login");
    }

    /**
     * With today's rules the highest possible score is 90 (40 + 20 + 15 + 15), so the cap never applies yet.
     * It's here because the spec requires it, and it keeps the score in range if a rule is added later.
     */
    static int capped(int score) {
        return Math.min(score, MAX_SCORE);
    }
}
