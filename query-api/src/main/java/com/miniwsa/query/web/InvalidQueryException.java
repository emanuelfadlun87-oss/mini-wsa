package com.miniwsa.query.web;

import com.miniwsa.common.error.ValidationError;

import java.util.List;

/** Query parameters are missing or invalid; answered with 400 and one error per bad parameter. */
public class InvalidQueryException extends RuntimeException {

    private final List<ValidationError> errors;

    public InvalidQueryException(List<ValidationError> errors) {
        super("invalid query parameters: " + errors);
        // An unmodifiable copy: nobody can change the errors after the exception is thrown.
        this.errors = List.copyOf(errors);
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
