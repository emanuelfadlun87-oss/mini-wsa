package com.miniwsa.domain;

/**
 * What the edge did with the request ({@code action} in a DLR).
 *
 * <p>The action adds points to the threat score: see {@code ThreatScorer}.
 */
public enum Action {
    /** The request was blocked. */
    DENY,
    /** The request was let through and an alert was raised. */
    ALERT,
    /** The request was let through and only logged. */
    MONITOR
}
