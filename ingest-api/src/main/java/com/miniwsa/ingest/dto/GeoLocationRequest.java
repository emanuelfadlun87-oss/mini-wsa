package com.miniwsa.ingest.dto;

import jakarta.validation.constraints.Size;

import static com.miniwsa.ingest.dto.SecurityEventRequest.SHORT_TEXT;
import static com.miniwsa.ingest.dto.SecurityEventRequest.TOO_LONG;

/**
 * The optional {@code geoLocation} object of an incoming event. Both parts are optional, so only their length is
 * checked.
 */
public record GeoLocationRequest(
        @Size(max = SHORT_TEXT, message = TOO_LONG) String country,
        @Size(max = SHORT_TEXT, message = TOO_LONG) String city) {
}
