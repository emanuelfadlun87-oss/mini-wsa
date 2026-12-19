package com.miniwsa.ingest.validation;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;


import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code @IsoTimestamp} annotation, on a small record made for the test. The rule itself is in
 * {@code IsoTimestamps}, shared with the query API.
 */
class IsoTimestampTest {

    record Holder(@IsoTimestamp String timestamp) {
    }

    // The real Jakarta Validation, built once for all the tests of this class.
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

    /** {@code @NotBlank} reports a missing value, so this annotation must not add a second error. */
    @Test
    void leavesNullAndBlankToNotBlank() {
        assertThat(validator.validate(new Holder(null))).isEmpty();
        assertThat(validator.validate(new Holder(" "))).isEmpty();
    }
}
