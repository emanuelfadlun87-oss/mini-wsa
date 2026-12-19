package com.miniwsa.query.stats;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.query.stats.StatsSummary.ActionCount;
import com.miniwsa.query.stats.StatsSummary.AttackerStats;
import com.miniwsa.query.stats.StatsSummary.CategoryStats;
import com.miniwsa.query.stats.StatsSummary.PathCount;
import com.miniwsa.query.web.QueryParameters;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests the HTTP layer of the stats API (parameters in, status and JSON out) with the real service and error handler,
 * but no ClickHouse: the repository is a mock. The SQL itself is tested in {@link StatsRepositoryTest}.
 */
@WebMvcTest(StatsController.class)
@Import(StatsService.class)
class StatsControllerTest {

    private static final String FROM = "2026-05-20T14:00:00Z";
    private static final String TO = "2026-05-20T15:00:00Z";

    @Autowired
    MockMvc mvc;

    // A fake that Mockito makes: each test decides what it returns.
    @MockitoBean
    StatsRepository repository;

    /** The example response from the assignment, including averages rounded to one decimal. */
    @Test
    void returnsTheSummaryInTheAssignmentsShape() throws Exception {
        when(repository.summarize(any())).thenReturn(new StatsSummary(1523,
                List.of(new CategoryStats(Category.INJECTION, 450, 72.25), new CategoryStats(Category.BOT, 380, 45.14)),
                List.of(new ActionCount(Action.DENY, 890), new ActionCount(Action.ALERT, 433),
                        new ActionCount(Action.MONITOR, 200)),
                List.of(new AttackerStats("203.0.113.42", 87, 81.1666)),
                List.of(new PathCount("/api/v1/login", 234))));

        mvc.perform(get("/v1/stats/summary").param("configId", "14227").param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configId").value(14227))
                .andExpect(jsonPath("$.timeRange.from").value(FROM))
                .andExpect(jsonPath("$.timeRange.to").value(TO))
                .andExpect(jsonPath("$.totalEvents").value(1523))
                .andExpect(jsonPath("$.byCategory.INJECTION.count").value(450))
                .andExpect(jsonPath("$.byCategory.INJECTION.avgThreatScore").value(72.3))
                .andExpect(jsonPath("$.byCategory.BOT.avgThreatScore").value(45.1))
                .andExpect(jsonPath("$.byAction.DENY").value(890))
                .andExpect(jsonPath("$.byAction.MONITOR").value(200))
                .andExpect(jsonPath("$.topAttackers[0].clientIp").value("203.0.113.42"))
                .andExpect(jsonPath("$.topAttackers[0].count").value(87))
                .andExpect(jsonPath("$.topAttackers[0].avgThreatScore").value(81.2))
                .andExpect(jsonPath("$.topTargetedPaths[0].path").value("/api/v1/login"))
                .andExpect(jsonPath("$.topTargetedPaths[0].count").value(234));

        verify(repository).summarize(new StatsQuery(14227L, Instant.parse(FROM), Instant.parse(TO)));
    }

    /** The largest category comes first in the JSON too. A normal HashMap would lose that order. */
    @Test
    void keepsTheRepositorysOrderInTheJsonObjects() throws Exception {
        when(repository.summarize(any())).thenReturn(new StatsSummary(3,
                List.of(new CategoryStats(Category.XSS, 2, 10), new CategoryStats(Category.BOT, 1, 10)),
                List.of(new ActionCount(Action.MONITOR, 2), new ActionCount(Action.DENY, 1)),
                List.of(), List.of()));

        String body = mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body)
                .containsSubsequence("\"XSS\"", "\"BOT\"")
                .containsSubsequence("\"MONITOR\"", "\"DENY\"");
    }

    /** configId is null in the response, not missing, so it's clear that it covers all of them. */
    @Test
    void withoutConfigIdAggregatesAllConfigurations() throws Exception {
        when(repository.summarize(any())).thenReturn(new StatsSummary(0, List.of(), List.of(), List.of(), List.of()));

        mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configId").value(nullValue()))
                .andExpect(jsonPath("$.totalEvents").value(0))
                .andExpect(jsonPath("$.byCategory").isEmpty())
                .andExpect(jsonPath("$.byAction").isEmpty())
                .andExpect(jsonPath("$.topAttackers").isEmpty())
                .andExpect(jsonPath("$.topTargetedPaths").isEmpty());

        verify(repository).summarize(new StatsQuery(null, Instant.parse(FROM), Instant.parse(TO)));
    }

    @Test
    void acceptsAnOffsetAndConvertsItToUtc() throws Exception {
        when(repository.summarize(any())).thenReturn(new StatsSummary(0, List.of(), List.of(), List.of(), List.of()));

        mvc.perform(get("/v1/stats/summary").param("from", "2026-05-20T16:00:00+02:00").param("to", TO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timeRange.from").value(FROM));
    }

    /** A parameter has no position in a batch, so there's no index. */
    @Test
    void reportsEveryMissingParameter() throws Exception {
        mvc.perform(get("/v1/stats/summary"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[*].field", contains("from", "to")))
                .andExpect(jsonPath("$.errors[0].message").value("is required"))
                .andExpect(jsonPath("$.errors[0].index").doesNotExist());

        verify(repository, never()).summarize(any());
    }

    /** Not a number, a time without a zone, and not a time. */
    @Test
    void rejectsMalformedValues() throws Exception {
        mvc.perform(get("/v1/stats/summary").param("configId", "abc")
                        .param("from", "2026-05-20T14:00:00").param("to", "yesterday"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", contains("configId", "from", "to")))
                .andExpect(jsonPath("$.errors[0].message").value("must be a positive number"))
                .andExpect(jsonPath("$.errors[1].message").value(QueryParameters.TIMESTAMP_MESSAGE));
    }

    @Test
    void rejectsAConfigIdThatIsNotPositive() throws Exception {
        mvc.perform(get("/v1/stats/summary").param("configId", "0").param("from", FROM).param("to", TO))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("configId"));
    }

    @Test
    void rejectsARangeThatIsEmptyOrBackwards() throws Exception {
        mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", FROM))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("to"))
                .andExpect(jsonPath("$.errors[0].message").value("must be after from"));
        mvc.perform(get("/v1/stats/summary").param("from", TO).param("to", FROM))
                .andExpect(status().isBadRequest());
    }

    @Test
    void answers503WhenClickHouseIsUnreachable() throws Exception {
        when(repository.summarize(any())).thenThrow(
                new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection",
                        new SQLTransientConnectionException("Connection is not available, request timed out")));

        mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", TO))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.errors[0].message").value("data is unavailable right now, please retry"));
    }

    /** The connection can also break in the middle of a query. */
    @Test
    void answers503ForOtherResourceFailures() throws Exception {
        when(repository.summarize(any())).thenThrow(new DataAccessResourceFailureException("connection reset"));

        mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", TO))
                .andExpect(status().isServiceUnavailable());
    }

    /** 503 means "try again later". That would be wrong for a bug of ours, which fails every time. */
    @Test
    void aBugInTheSqlIsNotDisguisedAs503() {
        when(repository.summarize(any())).thenThrow(
                new BadSqlGrammarException("stats", "SELECT nope", new SQLException("Unknown column")));

        // No handler for it, so it isn't turned into 503: in a running server Spring answers 500.
        assertThatThrownBy(() ->
                        mvc.perform(get("/v1/stats/summary").param("from", FROM).param("to", TO)))
                .hasRootCauseInstanceOf(SQLException.class);
    }
}
