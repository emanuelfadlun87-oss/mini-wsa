package com.miniwsa.ingest.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The annotated string must be the exact name of one of the enum's constants (case-sensitive).
 *
 * <p>Example: {@code @EnumValue(Action.class)} accepts "DENY" but rejects "deny".
 * {@code null} and blank are valid here: {@code @NotBlank} reports those, so a missing value gets one error, not two.
 */
@Documented
@Constraint(validatedBy = EnumValueValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface EnumValue {

    /** The enum whose constant names are allowed. */
    Class<? extends Enum<?>> value();

    /** Default message; the validator replaces it with one that lists the allowed values. */
    String message() default "must be one of the allowed values";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
