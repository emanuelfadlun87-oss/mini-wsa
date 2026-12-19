package com.miniwsa.query.stats.dto;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The rounding of average scores, the only calculation in the response. */
class StatsSummaryResponseTest {

    /** Half up: 72.25 becomes 72.3, as people expect. */
    @ParameterizedTest
    @CsvSource({"72.25, 72.3", "72.24, 72.2", "45.14, 45.1", "81.1666, 81.2", "60, 60.0", "0, 0.0", "99.95, 100.0"})
    void roundsAveragesToOneDecimalHalfUp(double value, double expected) {
        assertThat(StatsSummaryResponse.oneDecimal(value)).isEqualTo(expected);
    }
}
