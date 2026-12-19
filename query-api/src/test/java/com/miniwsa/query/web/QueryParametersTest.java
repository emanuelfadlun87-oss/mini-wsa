package com.miniwsa.query.web;

import com.miniwsa.common.error.ValidationError;
import com.miniwsa.domain.Action;
import com.miniwsa.query.timeseries.Interval;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** Reading and checking query parameters, the same way for every endpoint of this API. */
class QueryParametersTest {

    // JUnit creates this class again for each test, so every test starts without errors.
    private final QueryParameters params = new QueryParameters();

    /** Spaces around the value are ignored, and the timestamp is converted to UTC. */
    @Test
    void readsValidValues() {
        assertThat(params.configId(" 14227 ")).isEqualTo(14227L);
        assertThat(params.timestamp("from", "2026-05-20T16:00:00+02:00", true))
                .isEqualTo(Instant.parse("2026-05-20T14:00:00Z"));
        assertThatCode(params::throwIfInvalid).doesNotThrowAnyException();
    }

    /** null means the client didn't send it, which is fine for an optional parameter. */
    @Test
    void missingOptionalValuesAreNull() {
        assertThat(params.configId(null)).isNull();
        assertThat(params.configId(" ")).isNull();
        assertThat(params.timestamp("from", "", false)).isNull();
        assertThatCode(params::throwIfInvalid).doesNotThrowAnyException();
    }

    /** The last value is a number, but too large for a long. */
    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-3", "1.5", "99999999999999999999"})
    void rejectsAConfigIdThatIsNotAPositiveLong(String value) {
        assertThat(params.configId(value)).isNull();

        assertThat(errors()).containsExactly(ValidationError.ofParameter("configId", "must be a positive number"));
    }

    /** Errors are collected and thrown together, so the client can fix them in one go. */
    @Test
    void reportsEveryProblemAtOnce() {
        params.configId("abc");
        params.timestamp("from", null, true);
        params.timestamp("to", "2026-05-20T14:00:00", true);

        assertThat(errors()).containsExactly(
                ValidationError.ofParameter("configId", "must be a positive number"),
                ValidationError.ofParameter("from", "is required"),
                ValidationError.ofParameter("to", QueryParameters.TIMESTAMP_MESSAGE));
    }

    /** The range [t, t) contains nothing, so it must be a mistake. */
    @Test
    void toMustBeAfterFrom() {
        Instant t = Instant.parse("2026-05-20T14:00:00Z");

        params.checkRange(t, t);

        assertThat(errors()).containsExactly(ValidationError.ofParameter("to", "must be after from"));
    }

    /** The missing end was already reported, or it's optional. */
    @Test
    void aRangeWithAMissingEndIsNotChecked() {
        params.checkRange(null, Instant.parse("2026-05-20T14:00:00Z"));

        assertThatCode(params::throwIfInvalid).doesNotThrowAnyException();
    }

    @Test
    void readsAnEnumByItsExactName() {
        assertThat(params.enumValue("action", "DENY", Action.class)).isEqualTo(Action.DENY);
        assertThat(params.enumValue("action", null, Action.class)).isNull();
        assertThatCode(params::throwIfInvalid).doesNotThrowAnyException();
    }

    @Test
    void rejectsAnEnumInTheWrongCaseAndListsTheAllowedValues() {
        assertThat(params.enumValue("action", "deny", Action.class)).isNull();

        assertThat(errors()).containsExactly(
                ValidationError.ofParameter("action", "must be one of DENY, ALERT, MONITOR"));
    }

    /** Both ends of the range are allowed. 20 is the default here. */
    @Test
    void readsANumberInRangeOrTheDefault() {
        assertThat(params.integer("limit", "50", 20, 1, 100)).isEqualTo(50);
        assertThat(params.integer("limit", "1", 20, 1, 100)).isEqualTo(1);
        assertThat(params.integer("limit", "100", 20, 1, 100)).isEqualTo(100);
        assertThat(params.integer("limit", null, 20, 1, 100)).isEqualTo(20);
        assertThatCode(params::throwIfInvalid).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-5", "abc", "2.5", "99999999999"})
    void rejectsANumberOutOfRangeOrNotWhole(String value) {
        params.integer("limit", value, 20, 1, 100);

        assertThat(errors()).containsExactly(ValidationError.ofParameter("limit", "must be a whole number from 1 to 100"));
    }

    /** The name in the API is 5m; the Java name FIVE_MINUTES is ours and isn't accepted. */
    @Test
    void readsAnEnumByItsApiNameAndCanRequireIt() {
        assertThat(params.oneOf("interval", "5m", Interval.class, Interval::label, true))
                .isEqualTo(Interval.FIVE_MINUTES);
        params.oneOf("interval", "FIVE_MINUTES", Interval.class, Interval::label, true);
        params.oneOf("interval", null, Interval.class, Interval::label, true);

        assertThat(errors()).containsExactly(
                ValidationError.ofParameter("interval", "must be one of 1m, 5m, 1h"),
                ValidationError.ofParameter("interval", "is required"));
    }

    /** The errors inside the exception, which the exception handler turns into the 400 body. */
    private List<ValidationError> errors() {
        return catchThrowableOfType(InvalidQueryException.class, params::throwIfInvalid).errors();
    }
}
