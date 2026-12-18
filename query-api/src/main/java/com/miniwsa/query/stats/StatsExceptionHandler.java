package com.miniwsa.query.stats;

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
 * Turns stats failures into the same {@code { "errors": [...] }} body as ingestion.
 */
@RestControllerAdvice(basePackageClasses = StatsController.class)
public class StatsExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(StatsExceptionHandler.class);

    /** Seconds a client should wait before retrying after a 503. */
    static final String RETRY_AFTER_SECONDS = "5";

    @ExceptionHandler(InvalidStatsQueryException.class)
    public ResponseEntity<ErrorResponse> invalidQuery(InvalidStatsQueryException e) {
        return ResponseEntity.badRequest().body(new ErrorResponse(e.errors()));
    }

    /**
     * ClickHouse is unreachable or timed out: Spring's JDBC layer reports that as a resource failure (no connection
     * within Hikari's 3 s) or a transient error. The request was fine, so 503 with {@code Retry-After}; the details go
     * to our log. Other database errors (e.g. bad SQL) are bugs, and stay a 500.
     */
    @ExceptionHandler({DataAccessResourceFailureException.class, TransientDataAccessException.class})
    public ResponseEntity<ErrorResponse> databaseUnavailable(RuntimeException e) {
        log.warn("Stats query failed: ClickHouse unavailable: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(new ErrorResponse(List.of(
                        ValidationError.ofRequest("statistics are unavailable right now, please retry"))));
    }
}
