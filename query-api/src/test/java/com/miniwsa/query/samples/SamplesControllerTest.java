package com.miniwsa.query.samples;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import com.miniwsa.query.web.QueryParameters;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests the HTTP layer of the samples API (parameters in, status and JSON out) with the real service and error
 * handler, but no ClickHouse: the repository is a mock. The SQL itself is tested in {@link SamplesRepositoryTest}.
 */
@WebMvcTest(SamplesController.class)
@Import(SamplesService.class)
class SamplesControllerTest {

    private static final String URL = "/v1/events/samples";

    @Autowired
    MockMvc mvc;

    // A fake that Mockito makes: each test decides what it returns.
    @MockitoBean
    SamplesRepository repository;

    /** The assignment's sample event, enriched. */
    private static final EnrichedEvent FULL = new EnrichedEvent(new SecurityEvent("evt-00132",
            Instant.parse("2026-05-20T14:32:10Z"), 14227, "pol_web1", "203.0.113.42", "www.example.com",
            "/api/v1/login", "POST", 403, "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
            new Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION),
            Action.DENY, new GeoLocation("CN", "Beijing"), 1024L, 256L, Instant.parse("2026-05-20T14:32:11.204Z")),
            "SQL/Command Injection", 75);

    /** An event with only the required fields. */
    private static final EnrichedEvent MINIMAL = new EnrichedEvent(new SecurityEvent("evt-minimal",
            Instant.parse("2026-05-20T14:30:00Z"), 1, null, "2001:db8::1", "h", "/", "GET", null, null,
            new Rule("1", null, null, Severity.LOW, Category.BOT), Action.MONITOR, null, null, null,
            Instant.parse("2026-05-20T14:30:01Z")), "Bot Activity", 10);

    /** Every field, one by one: this is the contract with the clients. */
    @Test
    void returnsAPageOfEventsInTheIngestShapePlusEnrichment() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(57, List.of(FULL)));

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(57))
                .andExpect(jsonPath("$.limit").value(20))
                .andExpect(jsonPath("$.offset").value(0))
                .andExpect(jsonPath("$.events[0].eventId").value("evt-00132"))
                .andExpect(jsonPath("$.events[0].timestamp").value("2026-05-20T14:32:10Z"))
                .andExpect(jsonPath("$.events[0].receivedAt").value("2026-05-20T14:32:11.204Z"))
                .andExpect(jsonPath("$.events[0].configId").value(14227))
                .andExpect(jsonPath("$.events[0].policyId").value("pol_web1"))
                .andExpect(jsonPath("$.events[0].clientIp").value("203.0.113.42"))
                .andExpect(jsonPath("$.events[0].hostname").value("www.example.com"))
                .andExpect(jsonPath("$.events[0].path").value("/api/v1/login"))
                .andExpect(jsonPath("$.events[0].method").value("POST"))
                .andExpect(jsonPath("$.events[0].statusCode").value(403))
                .andExpect(jsonPath("$.events[0].userAgent").value("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"))
                .andExpect(jsonPath("$.events[0].rule.id").value("950001"))
                .andExpect(jsonPath("$.events[0].rule.name").value("SQL_INJECTION"))
                .andExpect(jsonPath("$.events[0].rule.message").value("SQL Injection Attack Detected"))
                .andExpect(jsonPath("$.events[0].rule.severity").value("CRITICAL"))
                .andExpect(jsonPath("$.events[0].rule.category").value("INJECTION"))
                .andExpect(jsonPath("$.events[0].action").value("DENY"))
                .andExpect(jsonPath("$.events[0].geoLocation.country").value("CN"))
                .andExpect(jsonPath("$.events[0].geoLocation.city").value("Beijing"))
                .andExpect(jsonPath("$.events[0].requestSize").value(1024))
                .andExpect(jsonPath("$.events[0].responseSize").value(256))
                .andExpect(jsonPath("$.events[0].attackType").value("SQL/Command Injection"))
                .andExpect(jsonPath("$.events[0].threatScore").value(75));
    }

    /** Missing values aren't written as null, they aren't there at all. */
    @Test
    void leavesOutOptionalFieldsThatAreEmpty() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(1, List.of(MINIMAL)));

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.events[0].eventId").value("evt-minimal"))
                .andExpect(jsonPath("$.events[0].policyId").doesNotExist())
                .andExpect(jsonPath("$.events[0].statusCode").doesNotExist())
                .andExpect(jsonPath("$.events[0].userAgent").doesNotExist())
                .andExpect(jsonPath("$.events[0].rule.name").doesNotExist())
                .andExpect(jsonPath("$.events[0].rule.message").doesNotExist())
                .andExpect(jsonPath("$.events[0].geoLocation").doesNotExist())
                .andExpect(jsonPath("$.events[0].requestSize").doesNotExist())
                .andExpect(jsonPath("$.events[0].threatScore").value(10));
    }

    /** Also checks the defaults: limit 20, offset 0. */
    @Test
    void withoutParametersAsksForTheFirstPageOfEverything() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(0, List.of()));

        mvc.perform(get(URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.events").isEmpty());

        verify(repository).find(new SamplesQuery(null, null, null, null, null, 20, 0));
    }

    /** The from parameter has a +02:00 offset: the repository must get it in UTC. */
    @Test
    void passesEveryFilterToTheRepository() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(0, List.of()));

        mvc.perform(get(URL).param("configId", "14227")
                        .param("from", "2026-05-20T16:00:00+02:00").param("to", "2026-05-20T15:00:00Z")
                        .param("category", "INJECTION").param("action", "DENY")
                        .param("limit", "50").param("offset", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.limit").value(50))
                .andExpect(jsonPath("$.offset").value(100));

        verify(repository).find(new SamplesQuery(14227L, Instant.parse("2026-05-20T14:00:00Z"),
                Instant.parse("2026-05-20T15:00:00Z"), Category.INJECTION, Action.DENY, 50, 100));
    }

    @Test
    void eitherEndOfTheRangeMayBeLeftOut() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(0, List.of()));

        mvc.perform(get(URL).param("from", "2026-05-20T14:00:00Z")).andExpect(status().isOk());

        verify(repository).find(new SamplesQuery(null, Instant.parse("2026-05-20T14:00:00Z"), null, null, null, 20, 0));
    }

    @Test
    void reportsEveryBadParameterAtOnce() throws Exception {
        mvc.perform(get(URL).param("configId", "0").param("from", "yesterday")
                        .param("category", "injection").param("action", "BLOCK")
                        .param("limit", "500").param("offset", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field",
                        contains("configId", "from", "category", "action", "limit", "offset")))
                .andExpect(jsonPath("$.errors[0].message").value("must be a positive number"))
                .andExpect(jsonPath("$.errors[1].message").value(QueryParameters.TIMESTAMP_MESSAGE))
                .andExpect(jsonPath("$.errors[2].message")
                        .value("must be one of INJECTION, XSS, PROTOCOL_VIOLATION, DATA_LEAKAGE, BOT, DOS, RATE_LIMIT"))
                .andExpect(jsonPath("$.errors[3].message").value("must be one of DENY, ALERT, MONITOR"))
                .andExpect(jsonPath("$.errors[4].message").value("must be a whole number from 1 to 100"))
                .andExpect(jsonPath("$.errors[5].message").value("must be a whole number from 0 to 10000"));

        verify(repository, never()).find(any());
    }

    @Test
    void rejectsARangeThatIsEmptyOrBackwards() throws Exception {
        mvc.perform(get(URL).param("from", "2026-05-20T15:00:00Z").param("to", "2026-05-20T14:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("to"))
                .andExpect(jsonPath("$.errors[0].message").value("must be after from"));
    }

    /** The largest and smallest allowed values pass, and one more doesn't. */
    @Test
    void acceptsTheLimitsAtTheirBounds() throws Exception {
        when(repository.find(any())).thenReturn(new SamplesPage(0, List.of()));

        mvc.perform(get(URL).param("limit", "100").param("offset", "10000")).andExpect(status().isOk());
        mvc.perform(get(URL).param("limit", "1")).andExpect(status().isOk());
        mvc.perform(get(URL).param("offset", "10001")).andExpect(status().isBadRequest());
    }

    @Test
    void answers503WhenClickHouseIsUnreachable() throws Exception {
        when(repository.find(any())).thenThrow(new CannotGetJdbcConnectionException("Failed to obtain JDBC Connection"));

        mvc.perform(get(URL))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.errors[0].message").value("data is unavailable right now, please retry"));
    }
}
