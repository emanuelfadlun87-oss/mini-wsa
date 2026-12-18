package com.miniwsa.common.error;

import java.util.List;

/**
 * The body of a rejected request (400, 413, 503), the same for every API: {@code { "errors": [ ... ] }}.
 */
public record ErrorResponse(List<ValidationError> errors) {
}
