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
    void acceptsOnlyFourDigitYears() {
        assertThat(IsoTimestamps.parse("0000-01-01T00:00:00Z")).isPresent();
        assertThat(IsoTimestamps.parse("9999-12-31T23:59:59.999Z")).isPresent();

        // Valid ISO-8601 for Java, but far outside what can be counted in milliseconds or stored in ClickHouse.
        assertThat(IsoTimestamps.parse("-999999999-01-01T00:00:00Z")).isEmpty();
        assertThat(IsoTimestamps.parse("+999999999-12-31T23:59:59Z")).isEmpty();
        assertThat(IsoTimestamps.parse("+10000-01-01T00:00:00Z")).isEmpty();
        // 9999 on the local clock, but already the year 10000 in UTC
        assertThat(IsoTimestamps.parse("9999-12-31T23:00:00-02:00")).isEmpty();
    }

    @Test
    void rejectsMissingZoneAndGarbage() {
        assertThat(IsoTimestamps.parse("2026-05-20T14:32:10")).isEmpty();
        assertThat(IsoTimestamps.parse("2026-05-20")).isEmpty();
        assertThat(IsoTimestamps.parse("yesterday")).isEmpty();
    }
}
