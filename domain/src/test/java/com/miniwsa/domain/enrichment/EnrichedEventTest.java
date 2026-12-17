package com.miniwsa.domain.enrichment;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Severity;
import org.junit.jupiter.api.Test;

import static com.miniwsa.domain.enrichment.ThreatScorerTest.event;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class EnrichedEventTest {

    @Test
    void enrichAddsAttackTypeAndScoreAndKeepsTheEvent() {
        var event = event(Severity.CRITICAL, Action.DENY, "/api/v1/login");

        EnrichedEvent enriched = EnrichedEvent.enrich(event, true);

        assertThat(enriched.event()).isSameAs(event);
        assertThat(enriched.attackType()).isEqualTo("SQL/Command Injection");
        assertThat(enriched.threatScore()).isEqualTo(90);
    }

    @Test
    void rejectsScoreOutOfRange() {
        var event = event(Severity.LOW, Action.MONITOR, "/");

        assertThatIllegalArgumentException().isThrownBy(() -> new EnrichedEvent(event, "Bot Activity", 101));
        assertThatIllegalArgumentException().isThrownBy(() -> new EnrichedEvent(event, "Bot Activity", -1));
    }
}
