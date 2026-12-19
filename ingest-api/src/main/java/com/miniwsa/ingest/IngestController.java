package com.miniwsa.ingest;

import com.miniwsa.ingest.dto.IngestResponse;
import com.miniwsa.ingest.dto.SecurityEventRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * {@code POST /v1/events/ingest}: accepts one event or an array of events.
 *
 * <p>A single object is read as a list of one, thanks to Jackson's
 * {@code ACCEPT_SINGLE_VALUE_AS_ARRAY} (set in application.yml), so the rest of the code
 * only deals with lists. There's no {@code @Valid} here on purpose: {@link EventValidator}
 * validates each event itself, to report errors with the event's index.
 */
@RestController
public class IngestController {

    private final IngestService ingestService;

    public IngestController(IngestService ingestService) {
        this.ingestService = ingestService;
    }

    // Only HTTP here: Spring turns the JSON into records, the service does the work, and the result becomes JSON again.
    // Errors are thrown as exceptions, and IngestExceptionHandler turns them into 400, 413 or 503.
    @PostMapping(path = "/v1/events/ingest", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public IngestResponse ingest(@RequestBody List<SecurityEventRequest> events) {
        return ingestService.ingest(events);
    }
}
