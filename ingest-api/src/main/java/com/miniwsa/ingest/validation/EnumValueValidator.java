package com.miniwsa.ingest.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.Arrays;
import java.util.List;

/**
 * Checks {@link EnumValue}: the string must match an enum constant name exactly.
 */
public class EnumValueValidator implements ConstraintValidator<EnumValue, String> {

    private List<String> allowed;

    /** Called once, with the annotation: for {@code @EnumValue(Action.class)} the list is DENY, ALERT, MONITOR. */
    @Override
    public void initialize(EnumValue annotation) {
        allowed = Arrays.stream(annotation.value().getEnumConstants())
                .map(Enum::name)
                .toList();
    }

    /** Called for every value. Keeps no state between calls, so one validator can serve many requests at once. */
    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null || value.isBlank() || allowed.contains(value)) {
            return true;
        }
        // Replace the default message with one that names the allowed values,
        // e.g. "must be one of DENY, ALERT, MONITOR".
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate("must be one of " + String.join(", ", allowed))
                .addConstraintViolation();
        return false;
    }
}
