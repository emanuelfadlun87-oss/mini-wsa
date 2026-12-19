package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.SecurityEvent;

import java.util.Objects;

/**
 * A security event plus what the pipeline adds to it: the human-readable attack type and the threat score.
 * This is what gets stored ({@code receivedAt} is already part of the event).
 *
 * @param event       the original event, unchanged
 * @param attackType  e.g. "SQL/Command Injection", from {@link AttackClassifier}
 * @param threatScore 0 to 100, from {@link ThreatScorer}
 */
public record EnrichedEvent(SecurityEvent event, String attackType, int threatScore) {

    public EnrichedEvent {
        Objects.requireNonNull(event, "event is required");
        Objects.requireNonNull(attackType, "attackType is required");
        // A score out of range would be a bug in ThreatScorer. Failing here is better than storing a wrong number.
        if (threatScore < 0 || threatScore > ThreatScorer.MAX_SCORE) {
            throw new IllegalArgumentException("threatScore must be between 0 and 100, got " + threatScore);
        }
    }

    /**
     * Classifies and scores one event.
     *
     * @param repeatOffender whether the event's IP sent more than 5 events in the 10 minutes before it
     */
    public static EnrichedEvent enrich(SecurityEvent event, boolean repeatOffender) {
        return new EnrichedEvent(
                event,
                AttackClassifier.attackType(event.rule().category()),
                ThreatScorer.score(event, repeatOffender));
    }
}
