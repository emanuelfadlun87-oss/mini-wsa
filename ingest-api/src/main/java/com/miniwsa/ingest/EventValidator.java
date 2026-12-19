package com.miniwsa.ingest;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.common.time.IsoTimestamps;
import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.ingest.dto.GeoLocationRequest;
import com.miniwsa.ingest.dto.RuleRequest;
import com.miniwsa.ingest.dto.SecurityEventRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Validates incoming events and converts the valid ones into domain {@link SecurityEvent}s.
 *
 * <p>The field rules are declared as annotations on the request records, and Jakarta Validation
 * (Hibernate Validator) runs them. This class adds two things:
 * <ul>
 *   <li>It validates each event of a batch on its own, so every error carries the event's
 *       index and id.</li>
 *   <li>It checks the one rule that depends on the current time: an event can't be more than
 *       {@link #MAX_CLOCK_SKEW} in the future. That uses the injected {@link Clock}.</li>
 * </ul>
 */
@Component
public class EventValidator {

    /** How far ahead of our clock an event's timestamp may be, to allow for clock differences. */
    static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(5);

    // Both are passed in by Spring through the constructor, so a test can give its own (for example a fixed clock).
    private final Validator validator;
    private final Clock clock;

    public EventValidator(Validator validator, Clock clock) {
        this.validator = validator;
        this.clock = clock;
    }

    public ValidationResult validate(List<SecurityEventRequest> requests) {
        // One receivedAt for the whole batch: it arrived in a single request.
        Instant receivedAt = clock.instant();
        List<SecurityEvent> valid = new ArrayList<>();
        List<ValidationError> errors = new ArrayList<>();

        for (int index = 0; index < requests.size(); index++) {
            SecurityEventRequest request = requests.get(index);
            // The JSON array itself can contain null: [ {...}, null ].
            if (request == null) {
                errors.add(new ValidationError(index, null, null, "event must not be null"));
                continue;
            }
            // Don't stop at the first bad event: the client gets every problem of the batch in one answer.
            List<ValidationError> eventErrors = validateOne(index, request, receivedAt);
            if (eventErrors.isEmpty()) {
                valid.add(toDomain(request, receivedAt));
            } else {
                errors.addAll(eventErrors);
            }
        }
        return new ValidationResult(valid, errors);
    }

    private List<ValidationError> validateOne(int index, SecurityEventRequest request, Instant now) {
        List<ValidationError> errors = new ArrayList<>();
        // Runs every annotation (@NotBlank, @IpAddress, ...) and gives back one violation per broken rule.
        // The property path is the field's name, with a dot for nested ones: "rule.severity".
        for (ConstraintViolation<SecurityEventRequest> violation : validator.validate(request)) {
            errors.add(new ValidationError(
                    index, request.eventId(), violation.getPropertyPath().toString(), violation.getMessage()));
        }
        // The annotation already reports a badly formatted timestamp; here we only check a valid one.
        if (request.timestamp() != null) {
            // Read it as: if it parses, and it's after now + 5 minutes, add an error.
            IsoTimestamps.parse(request.timestamp())
                    .filter(timestamp -> timestamp.isAfter(now.plus(MAX_CLOCK_SKEW)))
                    .ifPresent(timestamp -> errors.add(new ValidationError(
                            index, request.eventId(), "timestamp",
                            "must not be more than " + MAX_CLOCK_SKEW.toMinutes() + " minutes in the future")));
        }
        // Validators return violations in no particular order; sort them so responses are stable.
        errors.sort(Comparator.comparing(ValidationError::field).thenComparing(ValidationError::message));
        return errors;
    }

    /** Only called after validation passed, so the parsing and enum lookups can't fail. */
    private SecurityEvent toDomain(SecurityEventRequest request, Instant receivedAt) {
        RuleRequest rule = request.rule();
        GeoLocationRequest geo = request.geoLocation();
        // From strings to real types: the timestamp becomes an Instant, "DENY" becomes Action.DENY, and so on.
        return new SecurityEvent(
                request.eventId(),
                IsoTimestamps.parse(request.timestamp()).orElseThrow(),
                request.configId(),
                request.policyId(),
                request.clientIp(),
                request.hostname(),
                request.path(),
                request.method(),
                request.statusCode(),
                request.userAgent(),
                new Rule(rule.id(), rule.name(), rule.message(),
                        Severity.valueOf(rule.severity()), Category.valueOf(rule.category())),
                Action.valueOf(request.action()),
                geo == null ? null : new GeoLocation(geo.country(), geo.city()),
                request.requestSize(),
                request.responseSize(),
                receivedAt);
    }
}
