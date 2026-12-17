package com.miniwsa.domain;

/**
 * What the edge did with the request ({@code action} in a DLR).
 */
public enum Action {
    /** The request was blocked. */
    DENY,
    /** The request was let through and an alert was raised. */
    ALERT,
    /** The request was let through and only logged. */
    MONITOR
}
