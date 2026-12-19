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

/** The {@code @IpAddress} annotation, on a small record made for the test. */
class IpAddressTest {

    record Holder(@IpAddress String ip) {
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
    @ValueSource(strings = {
            "203.0.113.42", "0.0.0.0", "255.255.255.255",
            "2001:db8::1", "::1", "::", "2001:0db8:0000:0000:0000:ff00:0042:8329", "::ffff:192.0.2.1"})
    void acceptsIpv4AndIpv6(String value) {
        assertThat(validator.validate(new Holder(value))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
    /** Hostnames are refused without looking them up: a validator must never make a network call. */
            "١.٢.٣.٤",   // digits, but not the ones an IP address is written with
            "256.1.1.1", "1.2.3", "1.2.3.4.5", "01.2.3.4", "1.2.3.-4", "1..3.4",
            "2001:db8::1::2", "12345::1", "localhost", "www.example.com", "fe80::1%eth0"})
    void rejectsInvalidAddressesAndHostnames(String value) {
        assertThat(validator.validate(new Holder(value)))
                .singleElement()
                .satisfies(v -> assertThat(v.getMessage()).isEqualTo("must be a valid IPv4 or IPv6 address"));
    }

    /** {@code @NotBlank} reports a missing value, so this annotation must not add a second error. */
    @Test
    void leavesNullAndBlankToNotBlank() {
        assertThat(validator.validate(new Holder(null))).isEmpty();
        assertThat(validator.validate(new Holder(""))).isEmpty();
    }
}
