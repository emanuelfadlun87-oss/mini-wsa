package com.miniwsa.ingest;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.ingest.dto.IngestResponse.AcceptedEvent;
import com.miniwsa.ingest.dto.IngestResponse;
import com.miniwsa.ingest.dto.SecurityEventRequest;
import com.miniwsa.ingest.publish.EventPublisher;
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
        // 1. The size of the batch, before any other work.
        if (requests.isEmpty()) {
            throw new BatchRejectedException(HttpStatus.BAD_REQUEST,
                    List.of(ValidationError.ofRequest("request must contain at least one event")));
        }
        if (requests.size() > properties.maxBatchSize()) {
            throw new BatchRejectedException(HttpStatus.PAYLOAD_TOO_LARGE,
                    List.of(ValidationError.ofRequest("request may contain at most " + properties.maxBatchSize()
                            + " events, got " + requests.size())));
        }

        // 2. Every event, one by one: the result holds the good ones (already converted) and the errors of the bad ones.
        ValidationResult result = validator.validate(requests);

        // 3. What to do with a partly valid batch.
        // ALL_OR_NOTHING: any error rejects the batch. PARTIAL: reject only if no event is valid.
        boolean reject = switch (properties.batchPolicy()) {
            case ALL_OR_NOTHING -> result.hasErrors();
            case PARTIAL -> result.validEvents().isEmpty();
        };
        if (reject) {
            throw new BatchRejectedException(HttpStatus.BAD_REQUEST, result.errors());
        }

        // 4. Waits until Kafka has stored every event, or throws (503). That's what makes the 201 below a real promise.
        publisher.publish(result.validEvents());

        // 5. The 201 body. result.errors() is empty unless the policy is PARTIAL.
        List<AcceptedEvent> accepted = result.validEvents().stream()
                .map(IngestService::toAccepted)
                .toList();
        return new IngestResponse(accepted.size(), accepted, result.errors());
    }

    private static AcceptedEvent toAccepted(SecurityEvent event) {
        return new AcceptedEvent(event.eventId(), event.receivedAt());
    }
}
