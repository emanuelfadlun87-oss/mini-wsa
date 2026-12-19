package com.miniwsa.domain;

import java.util.Objects;

/**
 * The security rule that fired for an event.
 *
 * @param id       rule identifier, e.g. "950001" (required)
 * @param name     rule name, e.g. "SQL_INJECTION" (optional)
 * @param message  human-readable description (optional)
 * @param severity how serious the rule is (required)
 * @param category the kind of attack the rule detects (required)
 */
public record Rule(
        String id,
        String name,
        String message,
        Severity severity,
        Category category) {

    // A "compact constructor": it runs before the fields are set, every time a Rule is created, so no Rule can exist
    // without its required parts.
    public Rule {
        Objects.requireNonNull(id, "rule.id is required");
        Objects.requireNonNull(severity, "rule.severity is required");
        Objects.requireNonNull(category, "rule.category is required");
    }
}
