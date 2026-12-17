package com.miniwsa.api.ingest;

import com.miniwsa.api.ingest.dto.ValidationError;
import org.springframework.http.HttpStatus;

import java.util.List;

/**
 * The request is refused as a whole; nothing was accepted.
 * {@code IngestExceptionHandler} turns it into a response with this status and these errors.
 */
public class BatchRejectedException extends RuntimeException {

    private final HttpStatus status;
    private final List<ValidationError> errors;

    public BatchRejectedException(HttpStatus status, List<ValidationError> errors) {
        super(status + ": " + errors.size() + " error(s)");
        this.status = status;
        this.errors = List.copyOf(errors);
    }

    public HttpStatus status() {
        return status;
    }

    public List<ValidationError> errors() {
        return errors;
    }
}
