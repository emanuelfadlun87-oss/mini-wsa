package com.miniwsa.common.error;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One problem with a request, returned in the 400, 413 and 503 bodies of every API.
 *
 * <p>Parts that don't apply are left out of the JSON: an error about the whole request (e.g. an empty batch)
 * has only a message, and one about a query parameter has only the parameter name and a message.
 *
 * @param index   position of the event in the request, or {@code null} if the error is about the whole request
 * @param eventId the event's id, if it sent one; helps clients find the event
 * @param field   path of the bad field, e.g. "rule.severity", or the query parameter, e.g. "from";
 *                {@code null} if it's about the whole event or request
 * @param message what is wrong, e.g. "must be one of CRITICAL, HIGH, MEDIUM, LOW"
 */
// NON_NULL: a null field isn't written at all, instead of appearing as "index": null.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationError(Integer index, String eventId, String field, String message) {

    /** An error about the request as a whole, not about one event. */
    public static ValidationError ofRequest(String message) {
        return new ValidationError(null, null, null, message);
    }

    /** An error about one query parameter, e.g. {@code from}. */
    public static ValidationError ofParameter(String name, String message) {
        return new ValidationError(null, null, name, message);
    }
}
