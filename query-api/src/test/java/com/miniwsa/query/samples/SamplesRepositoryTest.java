package com.miniwsa.query.samples;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.GeoLocation;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import com.miniwsa.domain.enrichment.EnrichedEvent;
import com.miniwsa.query.ClickHouseTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the samples SQL against a real ClickHouse (Testcontainers; same image and table as compose), with rows
 * inserted the way the stream processor stores them and background merges stopped, so duplicates really exist.
 */
@Testcontainers
class SamplesRepositoryTest {

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    private static final Instant T0 = Instant.parse("2026-05-20T14:00:00Z");

    private static JdbcTemplate jdbc;
    private static SamplesRepository repository;

    /** No Spring: the repository is created by hand, with a connection to the container. */
    @BeforeAll
    static void connect() {
        jdbc = ClickHouseTestSupport.jdbcTemplate(clickHouse);
        repository = new SamplesRepository(jdbc);
    }

    /** Every test starts with an empty table. */
    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    /** Records compare by value, so one comparison checks all the columns. */
    @Test
    void readsEveryColumnBackIntoTheDomainRecord() {
        EnrichedEvent stored = new EnrichedEvent(new SecurityEvent("evt-00132", Instant.parse("2026-05-20T14:32:10.123Z"),
                14227, "pol_web1", "203.0.113.42", "www.example.com", "/api/v1/login", "POST", 403,
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                new Rule("950001", "SQL_INJECTION", "SQL Injection Attack Detected", Severity.CRITICAL, Category.INJECTION),
                Action.DENY, new GeoLocation("CN", "Beijing"), 1024L, 256L, Instant.parse("2026-05-20T14:32:11.204Z")),
                "SQL/Command Injection", 75);
        ClickHouseTestSupport.insert(jdbc, stored);

        SamplesPage page = repository.find(all());

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.events()).containsExactly(stored);
    }

    /** JDBC returns 0 for a number that is NULL: the repository must turn it back into null. */
    @Test
    void emptyOptionalFieldsComeBackAsNull() {
        EnrichedEvent stored = new EnrichedEvent(new SecurityEvent("minimal", T0, 1, null, "2001:db8::1", "h", "/",
                "GET", null, null, new Rule("1", null, null, Severity.LOW, Category.BOT), Action.MONITOR, null,
                null, null, T0.plusSeconds(1)), "Bot Activity", 10);
        ClickHouseTestSupport.insert(jdbc, stored);

        assertThat(repository.find(all()).events()).containsExactly(stored);
    }

    /** Two events at the same time need a fixed order, or they could move between pages. */
    @Test
    void listsNewestFirstWithEventIdBreakingTies() {
        insert("old", 1, T0, "BOT", "MONITOR");
        insert("tie-a", 1, T0.plusSeconds(60), "BOT", "MONITOR");
        insert("tie-b", 1, T0.plusSeconds(60), "BOT", "MONITOR");
        insert("new", 1, T0.plusSeconds(120), "BOT", "MONITOR");

        assertThat(ids(repository.find(all()))).containsExactly("new", "tie-b", "tie-a", "old");
    }

    @Test
    void withoutFiltersListsEveryConfiguration() {
        insert("c1", 1, T0, "BOT", "MONITOR");
        insert("c2", 2, T0.plusSeconds(1), "XSS", "ALERT");

        SamplesPage page = repository.find(all());

        assertThat(page.total()).isEqualTo(2);
        assertThat(ids(page)).containsExactly("c2", "c1");
    }

    @Test
    void filtersOnEachParameterAndOnTheirCombination() {
        insert("c1-injection-deny", 1, T0.plusSeconds(1), "INJECTION", "DENY");
        insert("c1-injection-alert", 1, T0.plusSeconds(2), "INJECTION", "ALERT");
        insert("c1-bot-monitor", 1, T0.plusSeconds(3), "BOT", "MONITOR");
        insert("c2-injection-deny", 2, T0.plusSeconds(4), "INJECTION", "DENY");

        assertThat(ids(repository.find(query(1L, null, null, null, null))))
                .containsExactly("c1-bot-monitor", "c1-injection-alert", "c1-injection-deny");
        assertThat(ids(repository.find(query(null, null, null, Category.INJECTION, null))))
                .containsExactly("c2-injection-deny", "c1-injection-alert", "c1-injection-deny");
        assertThat(ids(repository.find(query(null, null, null, null, Action.DENY))))
                .containsExactly("c2-injection-deny", "c1-injection-deny");
        assertThat(ids(repository.find(query(1L, null, null, Category.INJECTION, Action.DENY))))
                .containsExactly("c1-injection-deny");
        assertThat(repository.find(query(3L, null, null, null, null)).total()).isZero();
    }

    /** One event on each side of each edge, one millisecond apart. */
    @Test
    void theRangeIncludesFromAndExcludesToAndEachEndIsOptional() {
        Instant from = T0.plusSeconds(60);
        Instant to = T0.plusSeconds(120);
        insert("before", 1, from.minusMillis(1), "BOT", "MONITOR");
        insert("at-from", 1, from, "BOT", "MONITOR");
        insert("last-ms", 1, to.minusMillis(1), "BOT", "MONITOR");
        insert("at-to", 1, to, "BOT", "MONITOR");

        assertThat(ids(repository.find(query(null, from, to, null, null)))).containsExactly("last-ms", "at-from");
        assertThat(ids(repository.find(query(null, from, null, null, null))))
                .containsExactly("at-to", "last-ms", "at-from");
        assertThat(ids(repository.find(query(null, null, to, null, null))))
                .containsExactly("last-ms", "at-from", "before");
    }

    @Test
    void consecutivePagesCoverEveryEventOnceAndShareTheTotal() {
        for (int i = 0; i < 25; i++) {
            // pairs of equal timestamps, so the tie-break decides where pages split (this test fails without it)
            insert("e%02d".formatted(i), 1, T0.plusSeconds(i / 2), "BOT", "MONITOR");
        }

        List<String> seen = new ArrayList<>();
        for (int offset : new int[] {0, 10, 20}) {
            SamplesPage page = repository.find(new SamplesQuery(null, null, null, null, null, 10, offset));
            assertThat(page.total()).isEqualTo(25);
            seen.addAll(ids(page));
        }

        assertThat(seen).hasSize(25).doesNotHaveDuplicates();
        assertThat(seen.getFirst()).isEqualTo("e24");
        assertThat(seen.getLast()).isEqualTo("e00");
    }

    /** Not an error: the client simply went past the last page. */
    @Test
    void anOffsetPastTheEndGivesAnEmptyPageButTheTotal() {
        insert("only", 1, T0, "BOT", "MONITOR");

        SamplesPage page = repository.find(new SamplesQuery(null, null, null, null, null, 20, 5));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.events()).isEmpty();
    }

    /** This is what FINAL is for: the table has three rows and the API shows two events. */
    @Test
    void anEventStoredTwiceIsListedAndCountedOnce() {
        insert("dup", 1, T0, "INJECTION", "DENY");
        insert("dup", 1, T0, "INJECTION", "DENY");
        insert("other", 1, T0.plusSeconds(1), "INJECTION", "DENY");

        SamplesPage page = repository.find(all());

        assertThat(jdbc.queryForObject("SELECT count() FROM security_events", Long.class))
                .as("both copies are really stored").isEqualTo(3);
        assertThat(page.total()).isEqualTo(2);
        assertThat(ids(page)).containsExactly("other", "dup");
    }

    @Test
    void anEmptyTableGivesZeroAndNoEvents() {
        SamplesPage page = repository.find(all());

        assertThat(page.total()).isZero();
        assertThat(page.events()).isEmpty();
    }

    /** No filters, and the largest page. */
    private static SamplesQuery all() {
        return query(null, null, null, null, null);
    }

    private static SamplesQuery query(Long configId, Instant from, Instant to, Category category, Action action) {
        return new SamplesQuery(configId, from, to, category, action, SamplesQuery.MAX_LIMIT, 0);
    }

    private static List<String> ids(SamplesPage page) {
        return page.events().stream().map(e -> e.event().eventId()).toList();
    }

    private static void insert(String eventId, long configId, Instant timestamp, String category, String action) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, timestamp, "203.0.113.1", "/", category, action, 10);
    }
}
