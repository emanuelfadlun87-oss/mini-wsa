package com.miniwsa.generator;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.generator.Catalog.Location;
import com.miniwsa.generator.Catalog.RuleTemplate;
import com.miniwsa.generator.Catalog.Target;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Generates realistic random security events, returned in timestamp order (the order to send them in: the stream
 * processor drops events that arrive more than its watermark delay behind the newest one).
 *
 * <p>Two kinds of events are mixed:
 * <ul>
 *   <li><b>Attack waves</b> ({@code waveShare} of the events): bursts of {@value #WAVE_MIN_EVENTS} to
 *       {@value #WAVE_MAX_EVENTS} events from one attacker IP, with one rule on one path of one site, packed into 30
 *       to 120 seconds. That's more than 5 events in 10 minutes, so from its 7th event a wave gets the repeat-offender
 *       bonus, and its IP leads the stats' top attackers.</li>
 *   <li><b>Background noise</b>: single events from a large pool of IPs, rarely more than a few per IP.</li>
 * </ul>
 *
 * <p>It only builds events; writing or sending them is someone else's job. Everything random comes from the given
 * {@link Random} and the time from the given {@link Clock}, so a fixed seed and clock give the same events every time.
 */
public class EventGenerator {

    static final int WAVE_MIN_EVENTS = 20;
    static final int WAVE_MAX_EVENTS = 150;
    static final Duration WAVE_MIN_DURATION = Duration.ofSeconds(30);
    static final Duration WAVE_MAX_DURATION = Duration.ofSeconds(120);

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
        // Example: 10,000 events with a wave share of 0.4 → 4,000 in waves, 6,000 as background.
        int waveEvents = (int) Math.round(settings.count() * settings.waveShare());
        List<GeneratedEvent> events = new ArrayList<>(settings.count());
        events.addAll(waves(settings, waveEvents, start, end));
        for (int i = waveEvents; i < settings.count(); i++) {
            events.add(background(settings, randomTimeBetween(start, end)));
        }
        // Waves and noise interleave in time, as they would at the edge.
        events.sort(Comparator.comparing(GeneratedEvent::timestamp));
        return events;
    }

    /** Waves until {@code total} events are used up; each wave has its own attacker IP. */
    private List<GeneratedEvent> waves(GeneratorSettings settings, int total, Instant start, Instant end) {
        List<GeneratedEvent> events = new ArrayList<>(total);
        Set<String> attackers = new HashSet<>();
        while (events.size() < total) {
            // The last wave may be smaller, so the total is exactly what was asked for.
            int size = (int) Math.min(between(WAVE_MIN_EVENTS, WAVE_MAX_EVENTS), total - events.size());
            events.addAll(wave(settings, size, newAttacker(attackers), start, end));
        }
        return events;
    }

    /**
     * One wave: one attacker IP sending {@code size} requests that fire the same rule on the same path of the same
     * site, with the same response from the WAF, within a short stretch of time inside {@code [start, end]}.
     */
    private List<GeneratedEvent> wave(GeneratorSettings settings, int size, String attackerIp, Instant start,
                                      Instant end) {
        Duration length = Duration.ofMillis(between((int) WAVE_MIN_DURATION.toMillis(),
                (int) WAVE_MAX_DURATION.toMillis()));
        // A very short --span (30s) may be shorter than the wave: shorten the wave to fit.
        if (length.compareTo(Duration.between(start, end)) > 0) {
            length = Duration.between(start, end);
        }
        Instant waveStart = randomTimeBetween(start, end.minus(length));
        Instant waveEnd = waveStart.plus(length);

        // Chosen once, before the loop: every event of the wave shares them. Only the id, time, policy and sizes vary.
        RuleTemplate rule = pick(Catalog.RULES);
        Target target = pick(rule.targets());
        long configId = pick(settings.configIds());
        String hostname = pick(Catalog.HOSTNAMES);
        Action action = weighted(Catalog.ACTION_WEIGHTS);
        String userAgent = userAgent(rule.category());
        Location location = pick(Catalog.LOCATIONS);

        List<GeneratedEvent> events = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            events.add(event(randomTimeBetween(waveStart, waveEnd), configId, hostname, attackerIp, rule, target,
                    action, userAgent, location));
        }
        return events;
    }

    /** An attacker IP no earlier wave used, so each wave is one source (there are 762 to choose from). */
    private String newAttacker(Set<String> used) {
        for (int attempt = 0; attempt < 1_000; attempt++) {
            String ip = pick(Catalog.ATTACKER_PREFIXES) + (1 + random.nextInt(254));
            // add() returns false if the IP was already in the set.
            if (used.add(ip)) {
                return ip;
            }
        }
        // More waves than attacker addresses: let them share (only with hundreds of thousands of wave events).
        return pick(Catalog.ATTACKER_PREFIXES) + (1 + random.nextInt(254));
    }

    /** One event of the everyday noise: a random IP, rule, request and site. */
    private GeneratedEvent background(GeneratorSettings settings, Instant timestamp) {
        RuleTemplate rule = pick(Catalog.RULES);
        return event(timestamp, pick(settings.configIds()), pick(Catalog.HOSTNAMES), backgroundIp(), rule,
                pick(rule.targets()), weighted(Catalog.ACTION_WEIGHTS), userAgent(rule.category()),
                chance(5) ? null : pick(Catalog.LOCATIONS));
    }

    /** An event with the given values, and the rest (id, policy, status, sizes) filled in to match. */
    private GeneratedEvent event(Instant timestamp, long configId, String hostname, String clientIp,
                                 RuleTemplate rule, Target target, Action action, String userAgent,
                                 Location location) {
        return new GeneratedEvent(
                eventId(),
                timestamp,
                configId,
                chance(10) ? null : pick(Catalog.POLICIES),
                clientIp,
                hostname,
                target.path(),
                target.method(),
                statusCode(rule.category(), action),
                userAgent,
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

    /** A background address from a large reserved pool; about 1 in 10 is IPv6. */
    private String backgroundIp() {
        if (chance(10)) {
            return Catalog.IPV6_PREFIX + Integer.toHexString(1 + random.nextInt(0xfffe));
        }
        return pick(Catalog.BACKGROUND_PREFIXES) + random.nextInt(256) + "." + (1 + random.nextInt(254));
    }

    /** A UUID built from the seeded {@link Random}, so a seed gives the same ids too. */
    private String eventId() {
        return "evt-" + new UUID(random.nextLong(), random.nextLong());
    }

    private Instant randomTimeBetween(Instant start, Instant end) {
        // nextDouble() is from 0 up to, not including, 1. The + 1 makes the last millisecond possible too.
        long millis = end.toEpochMilli() - start.toEpochMilli();
        return start.plusMillis((long) (random.nextDouble() * (millis + 1)));
    }

    private <T> T pick(List<T> values) {
        return values.get(random.nextInt(values.size()));
    }

    private <T> T weighted(Map<T, Integer> weights) {
        // Like a wheel with 100 slots: DENY has 50 of them, ALERT 30, MONITOR 20. Roll a slot, then walk along the
        // values and subtract each one's slots until the number drops below 0: that's whose slot it was.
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

    private boolean chance(int percent) {
        return random.nextInt(100) < percent;
    }

    private long between(int min, int max) {
        return min + random.nextInt(max - min + 1);
    }
}
