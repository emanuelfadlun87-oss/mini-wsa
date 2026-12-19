package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Category;

import java.util.Objects;

/**
 * Maps a rule category to the human-readable attack type shown to analysts.
 *
 * <p>The mapping is a {@code switch} expression with no {@code default}. Java requires a switch
 * expression over an enum to cover every constant, so adding a {@link Category} without an attack type
 * is a compile error, not a gap discovered in production.
 *
 * <p>Stateless and static: the stream processor calls it for every event, on any thread.
 */
public final class AttackClassifier {

    // Only static methods: a private constructor stops anyone from creating an instance.
    private AttackClassifier() {
    }

    public static String attackType(Category category) {
        Objects.requireNonNull(category, "category is required");
        return switch (category) {
            case INJECTION -> "SQL/Command Injection";
            case XSS -> "Cross-Site Scripting";
            case PROTOCOL_VIOLATION -> "Protocol Anomaly";
            case DATA_LEAKAGE -> "Data Exfiltration";
            case BOT -> "Bot Activity";
            case DOS -> "Denial of Service";
            case RATE_LIMIT -> "Rate Limiting";
        };
    }
}
