package com.miniwsa.api.ingest.dto;

import com.miniwsa.api.validation.EnumValue;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Severity;
import jakarta.validation.constraints.NotBlank;

/**
 * The {@code rule} object of an incoming event. Severity and category are strings, for the same
 * reason as in {@link SecurityEventRequest}.
 */
public record RuleRequest(
        @NotBlank(message = "is required") String id,
        String name,
        String message,
        @NotBlank(message = "is required") @EnumValue(Severity.class) String severity,
        @NotBlank(message = "is required") @EnumValue(Category.class) String category) {
}
