package com.miniwsa.ingest;

/**
 * What to do when only some events in a batch are valid. Chosen with {@code mini-wsa.ingest.batch-policy}.
 */
public enum BatchPolicy {
    /** Reject the whole batch with 400 and accept nothing. The default, matching the spec's 201/400. */
    ALL_OR_NOTHING,
    /** Accept the valid events (201) and report the invalid ones in the same response. */
    PARTIAL
}
