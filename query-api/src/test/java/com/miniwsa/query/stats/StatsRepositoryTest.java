package com.miniwsa.query.stats;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.query.ClickHouseTestSupport;
import com.miniwsa.query.stats.StatsSummary.ActionCount;
import com.miniwsa.query.stats.StatsSummary.AttackerStats;
import com.miniwsa.query.stats.StatsSummary.CategoryStats;
import com.miniwsa.query.stats.StatsSummary.PathCount;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Runs the real SQL against a real ClickHouse (Testcontainers; same image and table as compose), with rows inserted
 * the way the stream processor stores them. No Spring context: just the repository on a JdbcTemplate.
 */
@Testcontainers
class StatsRepositoryTest {

    @Container
    static final GenericContainer<?> clickHouse = ClickHouseTestSupport.container();

    private static final Instant FROM = Instant.parse("2026-05-20T14:00:00Z");
    private static final Instant TO = Instant.parse("2026-05-20T15:00:00Z");
    private static final StatsQuery CONFIG_1 = new StatsQuery(1L, FROM, TO);

    private static JdbcTemplate jdbc;
    private static StatsRepository repository;

    /** No Spring: the repository is created by hand, with a connection to the container. */
    @BeforeAll
    static void connect() {
        jdbc = ClickHouseTestSupport.jdbcTemplate(clickHouse);
        repository = new StatsRepository(jdbc);
    }

    /** Every test starts with an empty table. */
    @BeforeEach
    void emptyTable() {
        ClickHouseTestSupport.resetTable(jdbc);
    }

    /** Five events small enough to count by hand. Equal counts are ordered by name. */
    @Test
    void countsByCategoryActionAttackerAndPath() {
        insert("e1", 1, at(1), "203.0.113.1", "/login", "INJECTION", "DENY", 80);
        insert("e2", 1, at(2), "203.0.113.1", "/login", "INJECTION", "DENY", 70);
        insert("e3", 1, at(3), "203.0.113.1", "/search", "INJECTION", "ALERT", 60);
        insert("e4", 1, at(4), "203.0.113.2", "/search", "BOT", "MONITOR", 20);
        insert("e5", 1, at(5), "203.0.113.3", "/login", "XSS", "ALERT", 45);

        StatsSummary summary = repository.summarize(CONFIG_1);

        assertThat(summary.totalEvents()).isEqualTo(5);
        assertThat(summary.byCategory()).containsExactly(
                new CategoryStats(Category.INJECTION, 3, 70.0),
                new CategoryStats(Category.BOT, 1, 20.0),
                new CategoryStats(Category.XSS, 1, 45.0));
        assertThat(summary.byAction()).containsExactly(
                new ActionCount(Action.ALERT, 2),
                new ActionCount(Action.DENY, 2),
                new ActionCount(Action.MONITOR, 1));
        assertThat(summary.topAttackers()).containsExactly(
                new AttackerStats("203.0.113.1", 3, 70.0),
                new AttackerStats("203.0.113.2", 1, 20.0),
                new AttackerStats("203.0.113.3", 1, 45.0));
        assertThat(summary.topTargetedPaths()).containsExactly(
                new PathCount("/login", 3),
                new PathCount("/search", 2));
    }

    @Test
    void anEventStoredTwiceCountsOnce() {
        // Two separate inserts of the same event, not merged yet (merges are stopped): FINAL collapses them.
        insert("dup", 1, at(1), "203.0.113.1", "/login", "INJECTION", "DENY", 80);
        insert("dup", 1, at(1), "203.0.113.1", "/login", "INJECTION", "DENY", 80);
        insert("other", 1, at(2), "203.0.113.1", "/login", "INJECTION", "DENY", 60);

        StatsSummary summary = repository.summarize(CONFIG_1);

        assertThat(jdbc.queryForObject("SELECT count() FROM security_events", Long.class))
                .as("both copies are really stored").isEqualTo(3);
        assertThat(summary.totalEvents()).isEqualTo(2);
        assertThat(summary.topAttackers()).containsExactly(new AttackerStats("203.0.113.1", 2, 70.0));
    }

    /** One event on each side of each edge, one millisecond apart: only the two in the middle count. */
    @Test
    void theRangeIncludesFromAndExcludesTo() {
        insert("before", 1, FROM.minusMillis(1), "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("at-from", 1, FROM, "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("last-ms", 1, TO.minusMillis(1), "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("at-to", 1, TO, "203.0.113.1", "/", "BOT", "MONITOR", 10);

        assertThat(repository.summarize(CONFIG_1).totalEvents()).isEqualTo(2);
    }

    @Test
    void filtersByConfigurationOrAggregatesAll() {
        insert("c1", 1, at(1), "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("c2-a", 2, at(2), "203.0.113.2", "/", "BOT", "MONITOR", 10);
        insert("c2-b", 2, at(3), "203.0.113.2", "/", "BOT", "MONITOR", 10);

        assertThat(repository.summarize(new StatsQuery(1L, FROM, TO)).totalEvents()).isEqualTo(1);
        assertThat(repository.summarize(new StatsQuery(2L, FROM, TO)).totalEvents()).isEqualTo(2);
        assertThat(repository.summarize(new StatsQuery(null, FROM, TO)).totalEvents()).isEqualTo(3);
        assertThat(repository.summarize(new StatsQuery(3L, FROM, TO)).totalEvents()).isZero();
    }

    @Test
    void listsTheTopTenWithTiesInNameOrder() {
        // 12 IPs: ip-01 has 3 events, ip-02 has 2, the other 10 have 1 each (a tie).
        int minute = 0;
        for (int ip = 1; ip <= 12; ip++) {
            int events = ip == 1 ? 3 : ip == 2 ? 2 : 1;
            for (int e = 0; e < events; e++) {
                insert("ip%02d-%d".formatted(ip, e), 1, at(++minute), "ip-%02d".formatted(ip), "/p%02d".formatted(ip),
                        "BOT", "MONITOR", 10);
            }
        }

        StatsSummary summary = repository.summarize(CONFIG_1);

        assertThat(summary.topAttackers()).hasSize(StatsRepository.TOP_N)
                .extracting(AttackerStats::clientIp)
                .containsExactly("ip-01", "ip-02", "ip-03", "ip-04", "ip-05", "ip-06", "ip-07", "ip-08", "ip-09", "ip-10");
        assertThat(summary.topTargetedPaths()).hasSize(StatsRepository.TOP_N)
                .extracting(PathCount::path).startsWith("/p01", "/p02", "/p03").endsWith("/p10");
    }

    /** (10 + 10 + 25) / 3 = 15. Rounding is for the response, so nothing is lost before it. */
    @Test
    void averagesAreNotRoundedHere() {
        insert("a", 1, at(1), "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("b", 1, at(2), "203.0.113.1", "/", "BOT", "MONITOR", 10);
        insert("c", 1, at(3), "203.0.113.1", "/", "BOT", "MONITOR", 25);

        CategoryStats bot = repository.summarize(CONFIG_1).byCategory().getFirst();

        assertThat(bot.avgThreatScore()).isCloseTo(15.0, within(1e-9));
    }

    @Test
    void anEmptyRangeGivesZeroAndEmptyLists() {
        insert("elsewhere", 1, TO.plus(Duration.ofDays(1)), "203.0.113.1", "/", "BOT", "MONITOR", 10);

        StatsSummary summary = repository.summarize(CONFIG_1);

        assertThat(summary.totalEvents()).isZero();
        assertThat(summary.byCategory()).isEmpty();
        assertThat(summary.byAction()).isEmpty();
        assertThat(summary.topAttackers()).isEmpty();
        assertThat(summary.topTargetedPaths()).isEmpty();
    }

    /** A time inside the range, {@code minute} minutes after {@link #FROM}. */
    private static Instant at(int minute) {
        return FROM.plus(Duration.ofMinutes(minute));
    }

    private static void insert(String eventId, long configId, Instant timestamp, String clientIp, String path,
                               String category, String action, int threatScore) {
        ClickHouseTestSupport.insert(jdbc, eventId, configId, timestamp, clientIp, path, category, action, threatScore);
    }
}
