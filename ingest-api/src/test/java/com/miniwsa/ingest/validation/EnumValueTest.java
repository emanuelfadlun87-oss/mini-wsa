package com.miniwsa.ingest.validation;

import com.miniwsa.domain.Action;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import jakarta.validation.ValidatorFactory;

import static org.assertj.core.api.Assertions.assertThat;

/** The {@code @EnumValue} annotation, on a small record made for the test. */
class EnumValueTest {

    record Holder(@EnumValue(Action.class) String action) {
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
    @ValueSource(strings = {"DENY", "ALERT", "MONITOR"})
    void acceptsEnumNames(String value) {
        assertThat(validator.validate(new Holder(value))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"deny", "Deny", "BLOCK", " DENY"})
    void rejectsAnythingElseCaseSensitively(String value) {
        assertThat(validator.validate(new Holder(value)))
                .extracting(ConstraintViolation::getMessage)
                .containsExactly("must be one of DENY, ALERT, MONITOR");
    }

    /** {@code @NotBlank} reports a missing value, so this annotation must not add a second error. */
    @Test
    void leavesNullAndBlankToNotBlank() {
        assertThat(validator.validate(new Holder(null))).isEmpty();
        assertThat(validator.validate(new Holder(""))).isEmpty();
    }
}
