package com.miniwsa.api.validation;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class IsoTimestampTest {

    record Holder(@IsoTimestamp String timestamp) {
    }

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-05-20T14:32:10Z", "2026-05-20T14:32:10.123Z", "2026-05-20T16:32:10+02:00"})
    void acceptsTimestampsWithZoneOrOffset(String value) {
        assertThat(validator.validate(new Holder(value))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-05-20T14:32:10", "2026-05-20", "20/05/2026 14:32", "2026-13-20T14:32:10Z", "yesterday"})
    void rejectsOtherFormats(String value) {
        assertThat(validator.validate(new Holder(value))).hasSize(1);
    }

    @Test
    void parseConvertsOffsetsToUtc() {
        assertThat(IsoTimestampValidator.parse("2026-05-20T16:32:10+02:00"))
                .contains(Instant.parse("2026-05-20T14:32:10Z"));
    }

    @Test
    void leavesNullAndBlankToNotBlank() {
        assertThat(validator.validate(new Holder(null))).isEmpty();
        assertThat(validator.validate(new Holder(" "))).isEmpty();
    }
}
