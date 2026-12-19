package com.miniwsa.domain;

/**
 * Where the client is, as resolved at the edge. Both parts are optional. It isn't used for the score.
 *
 * @param country ISO 3166-1 alpha-2 country code, e.g. "CN"
 * @param city    city name, e.g. "Beijing"
 */
public record GeoLocation(String country, String city) {
}
