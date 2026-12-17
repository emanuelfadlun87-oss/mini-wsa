package com.miniwsa.api.ingest;

/**
 * One problem with one event in a request, returned in the 400 body.
 *
 * @param index   position of the event in the request (0 for a single event)
 * @param eventId the event's id, if it sent one; helps clients find the event
 * @param field   path of the bad field, e.g. "rule.severity"
 * @param message what is wrong, e.g. "must be one of CRITICAL, HIGH, MEDIUM, LOW"
 */
public record ValidationError(int index, String eventId, String field, String message) {
}
