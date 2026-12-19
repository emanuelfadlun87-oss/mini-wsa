package com.miniwsa.query.stats;

import com.miniwsa.query.stats.dto.StatsSummaryResponse;
import com.miniwsa.query.web.QueryParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Checks the query parameters, reads the summary from ClickHouse and shapes the response.
 *
 * <p>The parameters are read with {@link QueryParameters}, like every endpoint of the query API.
 */
@Service
public class StatsService {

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
        // Each call reads one parameter and remembers its error, if any. Nothing is thrown until throwIfInvalid(), so the
        // client gets all the errors at once.
        QueryParameters params = new QueryParameters();
        Long config = params.configId(configId);
        Instant start = params.timestamp("from", from, true);
        Instant end = params.timestamp("to", to, true);
        params.checkRange(start, end);
        params.throwIfInvalid();
        return new StatsQuery(config, start, end);
    }
}
