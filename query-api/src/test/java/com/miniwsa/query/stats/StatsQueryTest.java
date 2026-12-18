package com.miniwsa.query.stats;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class StatsQueryTest {

    private static final Instant T = Instant.parse("2026-05-20T14:00:00Z");

    @Test
    void fromAndToAreRequired() {
        assertThatNullPointerException().isThrownBy(() -> new StatsQuery(1L, null, T)).withMessage("from is required");
        assertThatNullPointerException().isThrownBy(() -> new StatsQuery(1L, T, null)).withMessage("to is required");
    }

    @Test
    void fromMustBeBeforeTo() {
        assertThatIllegalArgumentException().isThrownBy(() -> new StatsQuery(1L, T, T))
                .withMessage("from must be before to");
        assertThatIllegalArgumentException().isThrownBy(() -> new StatsQuery(1L, T.plusSeconds(1), T));
    }
}
