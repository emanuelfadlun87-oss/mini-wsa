package com.miniwsa.query.samples;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * The limits that {@link SamplesQuery} checks itself. Clients get a 400 before this; it protects against our own
 * mistakes.
 */
class SamplesQueryTest {

    private static final Instant T = Instant.parse("2026-05-20T14:00:00Z");

    @Test
    void everyFilterIsOptional() {
        assertThatCode(() -> new SamplesQuery(null, null, null, null, null, 20, 0)).doesNotThrowAnyException();
        assertThatCode(() -> new SamplesQuery(null, null, null, null, null, 100, 10_000)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101})
    void limitIsBetween1And100(int limit) {
        assertThatIllegalArgumentException().isThrownBy(() -> new SamplesQuery(null, null, null, null, null, limit, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 10_001})
    void offsetIsBetween0And10000(int offset) {
        assertThatIllegalArgumentException().isThrownBy(() -> new SamplesQuery(null, null, null, null, null, 20, offset));
    }

    /** An empty range is a mistake, an open one isn't. */
    @Test
    void fromMustBeBeforeToWhenBothAreGiven() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SamplesQuery(null, T, T, null, null, 20, 0));
        assertThatCode(() -> new SamplesQuery(null, T, null, null, null, 20, 0)).doesNotThrowAnyException();
    }
}
