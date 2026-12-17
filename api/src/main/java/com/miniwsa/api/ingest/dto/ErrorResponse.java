package com.miniwsa.api.ingest.dto;

import java.util.List;

/**
 * The body of a rejected request (400, 413): {@code { "errors": [ ... ] }}.
 */
public record ErrorResponse(List<ValidationError> errors) {
}
