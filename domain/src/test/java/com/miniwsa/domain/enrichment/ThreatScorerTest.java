package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Rule;
import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.domain.Severity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** The scoring table of the assignment: severity + action + sensitive path + repeat offender, at most 100. */
class ThreatScorerTest {

    /** An event with the given severity, action and path; everything else fixed. */
    static SecurityEvent event(Severity severity, Action action, String path) {
        return new SecurityEvent("evt-1", Instant.parse("2026-05-20T14:32:10Z"), 14227L, null, "203.0.113.42",
                "www.example.com", path, "GET", null, null,
                new Rule("950001", null, null, severity, Category.INJECTION), action,
                null, null, null, Instant.parse("2026-05-20T14:32:11Z"));
    }

    /** Severity and action alone, on a path that adds nothing. */
    @ParameterizedTest(name = "{0} + {1} = {2}")
    @CsvSource({
            "CRITICAL, DENY,    60",
            "CRITICAL, ALERT,   50",
            "CRITICAL, MONITOR, 40",
            "HIGH,     DENY,    50",
            "HIGH,     MONITOR, 30",
            "MEDIUM,   ALERT,   30",
            "MEDIUM,   MONITOR, 20",
            "LOW,      DENY,    30",
            "LOW,      MONITOR, 10",
    })
    void addsSeverityAndActionPoints(Severity severity, Action action, int expected) {
        assertThat(ThreatScorer.score(event(severity, action, "/products"), false)).isEqualTo(expected);
    }

    /** Any path that contains /admin or /login, so /administrator counts too (a decision written in the README). */
    @ParameterizedTest
    @ValueSource(strings = {"/admin", "/api/v1/login", "/admin/users", "/administrator", "/user/login?next=/"})
    void sensitivePathAdds15(String path) {
        assertThat(ThreatScorer.score(event(Severity.LOW, Action.MONITOR, path), false)).isEqualTo(10 + 15);
    }

    /** The match is case-sensitive and needs the slash. */
    @ParameterizedTest
    @ValueSource(strings = {"/Admin", "/LOGIN", "/adm", "/log-in", "admin", "/products"})
    void otherPathsAddNothing(String path) {
        assertThat(ThreatScorer.score(event(Severity.LOW, Action.MONITOR, path), false)).isEqualTo(10);
    }

    @Test
    void pathWithBothAdminAndLoginAdds15Once() {
        assertThat(ThreatScorer.score(event(Severity.LOW, Action.MONITOR, "/admin/login"), false))
                .isEqualTo(10 + 15);
    }

    /** The same event with and without the bonus. Who is a repeat offender is decided by the window, not here. */
    @Test
    void repeatOffenderAdds15() {
        var event = event(Severity.MEDIUM, Action.ALERT, "/products");

        assertThat(ThreatScorer.score(event, true) - ThreatScorer.score(event, false)).isEqualTo(15);
    }

    /** The example from the README: 40 + 20 + 15 + 15. */
    @Test
    void criticalDenyOnLoginFromRepeatOffenderScores90() {
        assertThat(ThreatScorer.score(event(Severity.CRITICAL, Action.DENY, "/api/v1/login"), true)).isEqualTo(90);
    }

    @Test
    void lowestPossibleScoreIs10() {
        assertThat(ThreatScorer.score(event(Severity.LOW, Action.MONITOR, "/"), false)).isEqualTo(10);
    }

    /** With today's points a score can't pass 90, so the cap is tested on its own. */
    @ParameterizedTest
    @CsvSource({"90, 90", "100, 100", "101, 100", "130, 100"})
    void capsAt100(int raw, int expected) {
        assertThat(ThreatScorer.capped(raw)).isEqualTo(expected);
    }
}
