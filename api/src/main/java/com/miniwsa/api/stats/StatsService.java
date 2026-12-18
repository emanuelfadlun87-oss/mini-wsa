package com.miniwsa.api.stats;

import com.miniwsa.api.error.ValidationError;
import com.miniwsa.api.stats.dto.StatsSummaryResponse;
import com.miniwsa.api.validation.IsoTimestampValidator;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks the query parameters, reads the summary from ClickHouse and shapes the response.
 *
 * <p>The parameters arrive as strings and are checked here rather than by Spring's type conversion, so a bad value
 * gets the same {@code { "errors": [...] }} body as ingestion, with every problem reported at once.
 */
@Service
public class StatsService {

    static final String TIMESTAMP_MESSAGE =
            "must be an ISO-8601 timestamp with Z or an offset, e.g. 2026-05-20T14:00:00Z";

    private final StatsRepository repository;

    public StatsService(StatsRepository repository) {
        this.repository = repository;
    }

    public StatsSummaryResponse summary(String configId, String from, String to) {
        StatsQuery query = parse(configId, from, to);
        return StatsSummaryResponse.of(query, repository.summarize(query));
    }

    /**
     * Turns the raw parameters into a {@link StatsQuery}, or throws with one error per bad parameter.
     * {@code from} and {@code to} are required (without them a query would scan all history); {@code configId} is
     * optional: without it the stats cover every configuration.
     */
    static StatsQuery parse(String configId, String from, String to) {
        List<ValidationError> errors = new ArrayList<>();
        Long config = parseConfigId(configId, errors);
        Instant start = parseTimestamp("from", from, errors);
        Instant end = parseTimestamp("to", to, errors);
        if (start != null && end != null && !start.isBefore(end)) {
            errors.add(ValidationError.ofParameter("to", "must be after from"));
        }
        if (!errors.isEmpty()) {
            throw new InvalidStatsQueryException(errors);
        }
        return new StatsQuery(config, start, end);
    }

    private static Long parseConfigId(String value, List<ValidationError> errors) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(value.strip());
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        errors.add(ValidationError.ofParameter("configId", "must be a positive number"));
        return null;
    }

    private static Instant parseTimestamp(String name, String value, List<ValidationError> errors) {
        if (value == null || value.isBlank()) {
            errors.add(ValidationError.ofParameter(name, "is required"));
            return null;
        }
        return IsoTimestampValidator.parse(value.strip()).orElseGet(() -> {
            errors.add(ValidationError.ofParameter(name, TIMESTAMP_MESSAGE));
            return null;
        });
    }
}
