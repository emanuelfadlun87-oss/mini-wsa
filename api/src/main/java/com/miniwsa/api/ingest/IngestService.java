package com.miniwsa.api.ingest;

import com.miniwsa.api.ingest.dto.IngestResponse.AcceptedEvent;
import com.miniwsa.api.ingest.dto.IngestResponse;
import com.miniwsa.api.ingest.dto.SecurityEventRequest;
import com.miniwsa.api.ingest.dto.ValidationError;
import com.miniwsa.api.ingest.publish.EventPublisher;
import com.miniwsa.domain.SecurityEvent;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The ingest flow: check the batch size, validate, apply the batch policy, publish.
 */
@Service
public class IngestService {

    private final EventValidator validator;
    private final EventPublisher publisher;
    private final IngestProperties properties;

    public IngestService(EventValidator validator, EventPublisher publisher, IngestProperties properties) {
        this.validator = validator;
        this.publisher = publisher;
        this.properties = properties;
    }

    /**
     * @throws BatchRejectedException if nothing can be accepted: empty batch (400), too many
     *                                events (413), or invalid events under the current policy (400)
     */
    public IngestResponse ingest(List<SecurityEventRequest> requests) {
        if (requests.isEmpty()) {
            throw new BatchRejectedException(HttpStatus.BAD_REQUEST,
                    List.of(ValidationError.ofRequest("request must contain at least one event")));
        }
        if (requests.size() > properties.maxBatchSize()) {
            throw new BatchRejectedException(HttpStatus.PAYLOAD_TOO_LARGE,
                    List.of(ValidationError.ofRequest("request may contain at most " + properties.maxBatchSize()
                            + " events, got " + requests.size())));
        }

        ValidationResult result = validator.validate(requests);

        // ALL_OR_NOTHING: any error rejects the batch. PARTIAL: reject only if no event is valid.
        boolean reject = switch (properties.batchPolicy()) {
            case ALL_OR_NOTHING -> result.hasErrors();
            case PARTIAL -> result.validEvents().isEmpty();
        };
        if (reject) {
            throw new BatchRejectedException(HttpStatus.BAD_REQUEST, result.errors());
        }

        publisher.publish(result.validEvents());

        List<AcceptedEvent> accepted = result.validEvents().stream()
                .map(IngestService::toAccepted)
                .toList();
        return new IngestResponse(accepted.size(), accepted, result.errors());
    }

    private static AcceptedEvent toAccepted(SecurityEvent event) {
        return new AcceptedEvent(event.eventId(), event.receivedAt());
    }
}
