package com.miniwsa.ingest.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The annotated string must be an ISO-8601 date-time with a {@code Z} or an offset,
 * e.g. "2026-05-20T14:32:10Z" or "2026-05-20T16:32:10+02:00".
 *
 * <p>A date-time without a zone ("2026-05-20T14:32:10") is rejected: we couldn't know which
 * moment it means. {@code null} and blank are valid here: {@code @NotBlank} reports those,
 * so a missing value gets one error, not two.
 */
@Documented
// The class that does the check.
@Constraint(validatedBy = IsoTimestampValidator.class)
// Where it may be written. A record component is a field in a record's header.
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
// RUNTIME: kept in the compiled class, so the validator can find it while the app runs.
@Retention(RetentionPolicy.RUNTIME)
public @interface IsoTimestamp {

    // The error text when the check fails.
    String message() default "must be an ISO-8601 timestamp with Z or an offset, e.g. 2026-05-20T14:32:10Z";

    // groups and payload aren't used here, but Jakarta Validation requires every constraint to declare them.
    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
