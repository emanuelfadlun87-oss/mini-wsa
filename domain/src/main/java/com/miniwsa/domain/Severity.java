package com.miniwsa.domain;

/**
 * How serious the rule that fired is ({@code rule.severity} in a DLR).
 *
 * <p>No points here on purpose: how much each severity is worth is a scoring rule, so it lives in
 * {@code ThreatScorer} with the other scoring rules.
 */
public enum Severity {
    CRITICAL,
    HIGH,
    MEDIUM,
    LOW
}
