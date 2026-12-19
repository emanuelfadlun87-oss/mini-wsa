package com.miniwsa.ingest;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.domain.SecurityEvent;

import java.util.List;

/**
 * The outcome of validating a batch: the events that passed, converted to the domain model,
 * and the errors of the ones that didn't. What to do with a partly valid batch
 * (reject all, or accept the valid ones) is decided by the caller.
 */
public record ValidationResult(List<SecurityEvent> validEvents, List<ValidationError> errors) {

    /** True if at least one event of the batch is invalid. */
    public boolean hasErrors() {
        return !errors.isEmpty();
    }
}
