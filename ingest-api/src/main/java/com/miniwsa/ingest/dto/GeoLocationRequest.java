package com.miniwsa.ingest.dto;

/**
 * The optional {@code geoLocation} object of an incoming event.
 */
public record GeoLocationRequest(String country, String city) {
}
