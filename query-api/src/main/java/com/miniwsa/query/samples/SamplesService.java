package com.miniwsa.query.samples;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.query.samples.dto.SamplesResponse;
import com.miniwsa.query.web.QueryParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Checks the query parameters, reads one page of events from ClickHouse and shapes the response.
 */
@Service
public class SamplesService {

    private final SamplesRepository repository;

    public SamplesService(SamplesRepository repository) {
        this.repository = repository;
    }

    public SamplesResponse samples(String configId, String from, String to, String category, String action,
                                   String limit, String offset) {
        SamplesQuery query = parse(configId, from, to, category, action, limit, offset);
        return SamplesResponse.of(query, repository.find(query));
    }

    /**
     * Turns the raw parameters into a {@link SamplesQuery}, or throws with one error per bad parameter. Every filter
     * is optional (the assignment says so): without any, the response lists the latest events of all configurations.
     */
    static SamplesQuery parse(String configId, String from, String to, String category, String action,
                              String limit, String offset) {
        // Each call reads one parameter and remembers its error, if any. Nothing is thrown until throwIfInvalid().
        QueryParameters params = new QueryParameters();
        Long config = params.configId(configId);
        Instant start = params.timestamp("from", from, false);
        Instant end = params.timestamp("to", to, false);
        params.checkRange(start, end);
        Category cat = params.enumValue("category", category, Category.class);
        Action act = params.enumValue("action", action, Action.class);
        int lim = params.integer("limit", limit, SamplesQuery.DEFAULT_LIMIT, 1, SamplesQuery.MAX_LIMIT);
        int off = params.integer("offset", offset, 0, 0, SamplesQuery.MAX_OFFSET);
        params.throwIfInvalid();
        // Only valid values get here.
        return new SamplesQuery(config, start, end, cat, act, lim, off);
    }
}
