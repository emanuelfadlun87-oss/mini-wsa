package com.miniwsa.query.sql;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The WHERE clause on {@code security_events} for the filters that were given, with its parameters: shared by every
 * query of this API, so "which events match" means the same thing everywhere.
 *
 * <p>Only fixed SQL fragments go into the query text; every value from the request is a {@code ?} parameter, so
 * there's no SQL injection. Times are passed as epoch milliseconds, so no time zone is involved.
 *
 * @param where {@code "WHERE ..."}, or an empty string when there is no filter
 * @param args  the values for the {@code ?} in {@code where}, in order
 */
public record EventFilter(String where, Object[] args) {

    /** Events of one configuration ({@code null} = all) in {@code [from, to)} (a {@code null} end is open). */
    public static EventFilter of(Long configId, Instant from, Instant to) {
        return of(configId, from, to, null, null);
    }

    /** As above, and with this category and action; {@code null} = not filtered on. */
    public static EventFilter of(Long configId, Instant from, Instant to, Category category, Action action) {
        // The two lists grow together: each condition with a ? adds its value at the same position.
        // Example: configId and from given → "WHERE config_id = ? AND timestamp >= ...(?)" with args [14227, 1779285600000].
        List<String> conditions = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        if (configId != null) {
            conditions.add("config_id = ?");
            args.add(configId);
        }
        if (from != null) {
            conditions.add("timestamp >= fromUnixTimestamp64Milli(?, 'UTC')");
            args.add(from.toEpochMilli());
        }
        if (to != null) {
            // < and not <=: an event exactly at "to" belongs to the next range.
            conditions.add("timestamp < fromUnixTimestamp64Milli(?, 'UTC')");
            args.add(to.toEpochMilli());
        }
        if (category != null) {
            conditions.add("category = ?");
            args.add(category.name());
        }
        if (action != null) {
            conditions.add("action = ?");
            args.add(action.name());
        }
        String where = conditions.isEmpty() ? "" : "WHERE " + String.join(" AND ", conditions);
        return new EventFilter(where, args.toArray());
    }
}
