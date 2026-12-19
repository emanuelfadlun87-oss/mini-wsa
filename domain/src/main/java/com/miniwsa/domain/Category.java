package com.miniwsa.domain;

/**
 * The kind of attack a rule detects ({@code rule.category} in a DLR).
 *
 * <p>Each category has a readable attack type: see {@code AttackClassifier}.
 */
public enum Category {
    /** SQL injection, command injection, etc. */
    INJECTION,
    /** Cross-site scripting. */
    XSS,
    /** Malformed HTTP. */
    PROTOCOL_VIOLATION,
    /** Sensitive data exposure. */
    DATA_LEAKAGE,
    /** Bot or scraper activity. */
    BOT,
    /** Denial-of-service patterns. */
    DOS,
    /** Rate limiting triggered. */
    RATE_LIMIT
}
