package com.miniwsa.ingest.dto;

import com.miniwsa.domain.Category;
import com.miniwsa.domain.Severity;
import com.miniwsa.ingest.validation.EnumValue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import static com.miniwsa.ingest.dto.SecurityEventRequest.LONG_TEXT;
import static com.miniwsa.ingest.dto.SecurityEventRequest.SHORT_TEXT;
import static com.miniwsa.ingest.dto.SecurityEventRequest.TOO_LONG;

/**
 * The {@code rule} object of an incoming event. Severity and category are strings, for the same
 * reason as in {@link SecurityEventRequest}, and the texts have the same length limits.
 */
public record RuleRequest(
        @NotBlank(message = "is required") @Size(max = SHORT_TEXT, message = TOO_LONG) String id,
        @Size(max = SHORT_TEXT, message = TOO_LONG) String name,
        @Size(max = LONG_TEXT, message = TOO_LONG) String message,
        // NotBlank reports a missing value and EnumValue an unknown one, so each mistake gives exactly one error.
        @NotBlank(message = "is required") @EnumValue(Severity.class) String severity,
        @NotBlank(message = "is required") @EnumValue(Category.class) String category) {
}
