package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Severity;
import org.junit.jupiter.api.Test;

import static com.miniwsa.domain.enrichment.ThreatScorerTest.event;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** The event plus the two values we add to it: attack type and threat score. */
class EnrichedEventTest {

    /** 40 (CRITICAL) + 20 (DENY) + 15 (/login) + 15 (repeat offender) = 90. */
    @Test
    void enrichAddsAttackTypeAndScoreAndKeepsTheEvent() {
        var event = event(Severity.CRITICAL, Action.DENY, "/api/v1/login");

        EnrichedEvent enriched = EnrichedEvent.enrich(event, true);

        assertThat(enriched.event()).isSameAs(event);
        assertThat(enriched.attackType()).isEqualTo("SQL/Command Injection");
        assertThat(enriched.threatScore()).isEqualTo(90);
    }

    /** The score is always from 0 to 100, and the record refuses anything else. */
    @Test
    void rejectsScoreOutOfRange() {
        var event = event(Severity.LOW, Action.MONITOR, "/");

        assertThatIllegalArgumentException().isThrownBy(() -> new EnrichedEvent(event, "Bot Activity", 101));
        assertThatIllegalArgumentException().isThrownBy(() -> new EnrichedEvent(event, "Bot Activity", -1));
    }
}
