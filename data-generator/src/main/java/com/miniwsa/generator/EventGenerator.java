package com.miniwsa.generator;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.generator.Catalog.Location;
import com.miniwsa.generator.Catalog.RuleTemplate;
import com.miniwsa.generator.Catalog.Target;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Generates realistic random security events, returned in timestamp order (the order to send them in: the stream
 * processor drops events that arrive more than its watermark delay behind the newest one).
 *
 * <p>It only builds events; writing or sending them is someone else's job. Everything random comes from the given
 * {@link Random} and the time from the given {@link Clock}, so a fixed seed and clock give the same events every time.
 */
public class EventGenerator {

    private final Random random;
    private final Clock clock;

    public EventGenerator(Random random, Clock clock) {
        this.random = random;
        this.clock = clock;
    }

    public List<GeneratedEvent> generate(GeneratorSettings settings) {
        // Millisecond precision, like the storage (DateTime64(3)).
        Instant end = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Instant start = end.minus(settings.span());
        List<GeneratedEvent> events = new ArrayList<>(settings.count());
        for (int i = 0; i < settings.count(); i++) {
            events.add(background(settings, randomTimeBetween(start, end)));
        }
        events.sort(Comparator.comparing(GeneratedEvent::timestamp));
        return events;
    }

    /** One event of the everyday noise: a random IP, rule and request. */
    GeneratedEvent background(GeneratorSettings settings, Instant timestamp) {
        RuleTemplate rule = pick(Catalog.RULES);
        return event(settings, timestamp, randomIp(), rule, pick(rule.targets()));
    }

    /** An event for the given IP, rule and request, with the other fields filled in to match. */
    GeneratedEvent event(GeneratorSettings settings, Instant timestamp, String clientIp, RuleTemplate rule,
                         Target target) {
        Action action = weighted(Catalog.ACTION_WEIGHTS);
        Location location = chance(5) ? null : pick(Catalog.LOCATIONS);
        return new GeneratedEvent(
                eventId(),
                timestamp,
                pick(settings.configIds()),
                chance(10) ? null : pick(Catalog.POLICIES),
                clientIp,
                pick(Catalog.HOSTNAMES),
                target.path(),
                target.method(),
                statusCode(rule.category(), action),
                userAgent(rule.category()),
                new GeneratedEvent.Rule(rule.id(), rule.name(), rule.message(), rule.severity(), rule.category()),
                action,
                location == null ? null : new GeneratedEvent.GeoLocation(location.country(), location.city()),
                between(200, 5_000),
                action == Action.DENY ? between(150, 600) : between(500, 50_000));
    }

    /** What the edge answered: a block is 403 (429 for rate limits); otherwise the request went through. */
    static int statusCode(Category category, Action action) {
        if (action != Action.DENY) {
            return 200;
        }
        return category == Category.RATE_LIMIT ? 429 : 403;
    }

    /** Bots and scanners use tools; other attacks mostly hide behind a browser's user agent. Sometimes there is none. */
    private String userAgent(Category category) {
        if (chance(5)) {
            return null;
        }
        boolean tool = category == Category.BOT || chance(25);
        return pick(tool ? Catalog.TOOL_AGENTS : Catalog.BROWSER_AGENTS);
    }

    /** A random address from the documentation ranges; about 1 in 10 is IPv6. */
    String randomIp() {
        if (chance(10)) {
            return Catalog.IPV6_PREFIX + Integer.toHexString(1 + random.nextInt(0xfffe));
        }
        return pick(Catalog.IPV4_PREFIXES) + (1 + random.nextInt(254));
    }

    /** A UUID built from the seeded {@link Random}, so a seed gives the same ids too. */
    private String eventId() {
        return "evt-" + new UUID(random.nextLong(), random.nextLong());
    }

    Instant randomTimeBetween(Instant start, Instant end) {
        long millis = end.toEpochMilli() - start.toEpochMilli();
        return start.plusMillis((long) (random.nextDouble() * (millis + 1)));
    }

    <T> T pick(List<T> values) {
        return values.get(random.nextInt(values.size()));
    }

    private <T> T weighted(Map<T, Integer> weights) {
        int roll = random.nextInt(weights.values().stream().mapToInt(Integer::intValue).sum());
        // Sorted, so the same seed gives the same choice whatever order the map iterates in.
        for (Map.Entry<T, Integer> entry : weights.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getKey().toString())).toList()) {
            roll -= entry.getValue();
            if (roll < 0) {
                return entry.getKey();
            }
        }
        throw new IllegalStateException("weights must be positive");
    }

    boolean chance(int percent) {
        return random.nextInt(100) < percent;
    }

    private long between(int min, int max) {
        return min + random.nextInt(max - min + 1);
    }
}
