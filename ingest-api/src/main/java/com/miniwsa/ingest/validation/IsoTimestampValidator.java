package com.miniwsa.ingest.validation;

import com.miniwsa.common.time.IsoTimestamps;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/**
 * Checks {@link IsoTimestamp}, with the rule in {@link IsoTimestamps}, shared with the code that converts requests.
 */
public class IsoTimestampValidator implements ConstraintValidator<IsoTimestamp, String> {

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        // Missing values are left to NotBlank, so they get one error and not two.
        return value == null || value.isBlank() || IsoTimestamps.parse(value).isPresent();
    }
}
