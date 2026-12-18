package com.miniwsa.common.time;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IsoTimestampsTest {

    @Test
    void parsesZAndOffsetsToUtc() {
        assertThat(IsoTimestamps.parse("2026-05-20T14:32:10Z")).contains(Instant.parse("2026-05-20T14:32:10Z"));
        assertThat(IsoTimestamps.parse("2026-05-20T16:32:10+02:00")).contains(Instant.parse("2026-05-20T14:32:10Z"));
        assertThat(IsoTimestamps.parse("2026-05-20T14:32:10.123Z")).contains(Instant.parse("2026-05-20T14:32:10.123Z"));
    }

    @Test
    void rejectsMissingZoneAndGarbage() {
        assertThat(IsoTimestamps.parse("2026-05-20T14:32:10")).isEmpty();
        assertThat(IsoTimestamps.parse("2026-05-20")).isEmpty();
        assertThat(IsoTimestamps.parse("yesterday")).isEmpty();
    }
}
