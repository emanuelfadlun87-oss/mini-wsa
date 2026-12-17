package com.miniwsa.api.ingest;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.miniwsa.api.ingest.dto.ErrorResponse;
import com.miniwsa.api.ingest.dto.ValidationError;
import com.miniwsa.api.ingest.publish.EventPublishException;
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
            if (ref.getFieldName() != null) {
                fields.add(ref.getFieldName());
            } else if (index == null && ref.getIndex() >= 0) {
                index = ref.getIndex();
            }
        }
        if (fields.isEmpty()) {
            return new ValidationError(index, null, null, "must be a JSON object");
        }
        return new ValidationError(index, null, String.join(".", fields), expected(e.getTargetType()));
    }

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
