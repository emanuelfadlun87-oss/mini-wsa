package com.miniwsa.query.stats;

import com.miniwsa.common.error.ValidationError;

import java.util.List;

/** The query parameters are missing or invalid; answered with 400 and one error per bad parameter. */
public class InvalidStatsQueryException extends RuntimeException {

    private final List<ValidationError> errors;

    public InvalidStatsQueryException(List<ValidationError> errors) {
        super("invalid stats query: " + errors);
        this.errors = List.copyOf(errors);
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
