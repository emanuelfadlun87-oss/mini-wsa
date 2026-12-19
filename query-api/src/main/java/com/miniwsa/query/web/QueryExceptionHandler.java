package com.miniwsa.query.web;

import com.miniwsa.common.error.ErrorResponse;
import com.miniwsa.common.error.ValidationError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * Turns failures of every endpoint of the query API into the same {@code { "errors": [...] }} body as ingestion, so
 * stats and samples fail the same way.
 */
@RestControllerAdvice
public class QueryExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(QueryExceptionHandler.class);

    /** Seconds a client should wait before retrying after a 503. */
    static final String RETRY_AFTER_SECONDS = "5";

    static final String UNAVAILABLE_MESSAGE = "data is unavailable right now, please retry";

    // @RestControllerAdvice makes these methods apply to every controller of this app: when one throws, Spring looks for
    // the handler of that exception type here.
    @ExceptionHandler(InvalidQueryException.class)
    public ResponseEntity<ErrorResponse> invalidQuery(InvalidQueryException e) {
        return ResponseEntity.badRequest().body(new ErrorResponse(e.errors()));
    }

    /**
     * ClickHouse is unreachable or timed out: Spring's JDBC layer reports that as a resource failure (no connection
     * within Hikari's 3 s) or a transient error. The request was fine, so 503 with {@code Retry-After}; the details go
     * to our log. Other database errors (e.g. bad SQL) are bugs, and stay a 500.
     */
    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class})
    public ResponseEntity<ErrorResponse> databaseUnavailable(RuntimeException e) {
        log.warn("Query failed: ClickHouse unavailable: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(new ErrorResponse(List.of(ValidationError.ofRequest(UNAVAILABLE_MESSAGE))));
    }
}
