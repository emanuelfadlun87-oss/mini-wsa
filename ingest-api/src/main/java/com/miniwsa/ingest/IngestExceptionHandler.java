package com.miniwsa.ingest;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.miniwsa.common.error.ErrorResponse;
import com.miniwsa.common.error.ValidationError;
import com.miniwsa.ingest.publish.EventPublishException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns ingest failures into the {@code { "errors": [...] }} body, so clients get one error format
 * whatever went wrong.
 */
@RestControllerAdvice(basePackageClasses = IngestController.class)
public class IngestExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(IngestExceptionHandler.class);

    /** Seconds a client should wait before retrying after a 503. */
    static final String RETRY_AFTER_SECONDS = "5";

    /** Our own validation said no. The service already chose the status (400 or 413) and the errors. */
    @ExceptionHandler(BatchRejectedException.class)
    public ResponseEntity<ErrorResponse> batchRejected(BatchRejectedException e) {
        return ResponseEntity.status(e.status()).body(new ErrorResponse(e.errors()));
    }

    /**
     * Kafka is down or too slow. 503 tells the client the request was fine but should be retried later;
     * {@code Retry-After} says when. The details go to our log, not to the client.
     */
    @ExceptionHandler(EventPublishException.class)
    public ResponseEntity<ErrorResponse> publishFailed(EventPublishException e) {
        log.warn("Ingest failed: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(new ErrorResponse(List.of(
                        ValidationError.ofRequest("events could not be stored right now, please retry"))));
    }

    /**
     * The body couldn't be turned into events: not JSON at all, or a value of the wrong type
     * (e.g. {@code "configId": "abc"}). For a wrong type, Jackson tells us where it happened,
     * so we report the event index and field like any other validation error.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadable(HttpMessageNotReadableException e) {
        // MismatchedInputException = valid JSON, wrong type. Anything else = not JSON, or no body at all.
        ValidationError error = e.getCause() instanceof MismatchedInputException mismatch
                ? wrongType(mismatch)
                : ValidationError.ofRequest("request body must be a JSON event or an array of events");
        return ResponseEntity.badRequest().body(new ErrorResponse(List.of(error)));
    }

    private static ValidationError wrongType(MismatchedInputException e) {
        // The path is e.g. [2] -> "rule" -> "severity": the array index, then the field names.
        Integer index = null;
        List<String> fields = new ArrayList<>();
        for (JsonMappingException.Reference ref : e.getPath()) {
            // Each step of the path is either a field name or a position in the array.
            if (ref.getFieldName() != null) {
                fields.add(ref.getFieldName());
            } else if (index == null && ref.getIndex() >= 0) {
                index = ref.getIndex();
            }
        }
        // No field name: the event itself is wrong, for example a number where an object should be: [ 42 ].
        if (fields.isEmpty()) {
            return new ValidationError(index, null, null, "must be a JSON object");
        }
        return new ValidationError(index, null, String.join(".", fields), expected(e.getTargetType()));
    }

    /** Says what was expected in JSON words: a client doesn't know our Java types. */
    private static String expected(Class<?> type) {
        if (type == null) {
            return "has the wrong type";
        }
        if (Number.class.isAssignableFrom(type) || type.isPrimitive()) {
            return "must be a number";
        }
        if (type == String.class) {
            return "must be a string";
        }
        return "must be a JSON object";
    }
}
