package com.miniwsa.generator;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/** The generated events: valid, in order, varied, and the same again for the same seed. */
class EventGeneratorTest {

    private static final Instant NOW = Instant.parse("2026-05-20T14:32:10.123Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    /** A fixed seed and a fixed clock: the same "random" events in every run, so the test can't fail by chance. */
    private static List<GeneratedEvent> generate(long seed, int count) {
        return new EventGenerator(new Random(seed), CLOCK)
                .generate(new GeneratorSettings(count, Duration.ofMinutes(10), List.of(14227L, 20001L), 0.4));
    }

    @Test
    void generatesTheRequestedNumberOfEventsWithUniqueIds() {
        List<GeneratedEvent> events = generate(1, 2_000);

        assertThat(events).hasSize(2_000);
        assertThat(events).extracting(GeneratedEvent::eventId).doesNotHaveDuplicates()
                .allMatch(id -> id.startsWith("evt-"));
    }

    /** The order matters to the stream processor, and the API refuses events from the future. */
    @Test
    void timestampsAreInOrderInsideTheSpanAndNeverInTheFuture() {
        List<GeneratedEvent> events = generate(2, 2_000);

        assertThat(events).extracting(GeneratedEvent::timestamp)
                .isSortedAccordingTo(Comparator.naturalOrder())
                .allMatch(t -> !t.isBefore(NOW.minus(Duration.ofMinutes(10))) && !t.isAfter(NOW));
        // spread over the span, not bunched at one end
        assertThat(events.getFirst().timestamp()).isBefore(NOW.minus(Duration.ofMinutes(9)));
        assertThat(events.getLast().timestamp()).isAfter(NOW.minus(Duration.ofMinutes(1)));
    }

    @Test
    void theSameSeedGivesTheSameEventsAndAnotherSeedOthers() {
        assertThat(generate(42, 200)).isEqualTo(generate(42, 200));
        assertThat(generate(43, 200)).isNotEqualTo(generate(42, 200));
    }

    /** The fields that the ingest API requires. */
    @Test
    void everyRequiredFieldIsFilledAndConfigIdsComeFromTheSettings() {
        for (GeneratedEvent e : generate(3, 2_000)) {
            assertThat(e.eventId()).isNotBlank();
            assertThat(e.timestamp()).isNotNull();
            assertThat(e.configId()).isIn(14227L, 20001L);
            assertThat(e.clientIp()).isNotBlank();
            assertThat(e.hostname()).isNotBlank();
            assertThat(e.path()).startsWith("/");
            assertThat(e.method()).isIn("GET", "POST");
            assertThat(e.rule().id()).isNotBlank();
            assertThat(e.rule().severity()).isNotNull();
            assertThat(e.rule().category()).isNotNull();
            assertThat(e.action()).isNotNull();
        }
    }

    /** Ranges reserved for documentation and tests, so no real person's address ever shows up as an attacker. */
    @Test
    void clientIpsAreValidAddressesFromReservedRanges() throws Exception {
        List<String> ips = generate(4, 2_000).stream().map(GeneratedEvent::clientIp).toList();

        for (String ip : ips) {
            assertThat(ip).matches("(192\\.0\\.2|198\\.51\\.100|203\\.0\\.113|198\\.1[89]\\.\\d{1,3})\\.\\d{1,3}"
                    + "|2001:db8::[0-9a-f]{1,4}");
            InetAddress.getByName(ip); // a literal address is parsed, never looked up; throws if it's invalid
        }
        assertThat(ips).anyMatch(ip -> ip.contains(":")).anyMatch(ip -> ip.contains("."));
    }

    @Test
    void coversEveryCategoryAndActionAndUsesAllConfigs() {
        List<GeneratedEvent> events = generate(5, 2_000);

        assertThat(events.stream().map(e -> e.rule().category()).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(Category.values());
        assertThat(events.stream().map(GeneratedEvent::action).collect(Collectors.toSet()))
                .containsExactlyInAnyOrder(Action.DENY, Action.ALERT, Action.MONITOR);
        assertThat(events.stream().map(GeneratedEvent::configId).collect(Collectors.toSet()))
                .isEqualTo(Set.of(14227L, 20001L));
        assertThat(events).anyMatch(e -> e.path().contains("/login")).anyMatch(e -> e.path().contains("/admin"));
    }

    /** The weights are 50, 30 and 20, so with 5,000 events the order is clear. */
    @Test
    void denyIsTheMostCommonActionAndMonitorTheLeast() {
        var counts = generate(6, 5_000).stream()
                .collect(Collectors.groupingBy(GeneratedEvent::action, Collectors.counting()));

        assertThat(counts.get(Action.DENY)).isGreaterThan(counts.get(Action.ALERT));
        assertThat(counts.get(Action.ALERT)).isGreaterThan(counts.get(Action.MONITOR));
    }

    /** 403 for a blocked request and 429 for a rate limit. 200 when it was let through. */
    @Test
    void theStatusCodeFollowsTheAction() {
        assertThat(EventGenerator.statusCode(Category.INJECTION, Action.DENY)).isEqualTo(403);
        assertThat(EventGenerator.statusCode(Category.RATE_LIMIT, Action.DENY)).isEqualTo(429);
        assertThat(EventGenerator.statusCode(Category.INJECTION, Action.ALERT)).isEqualTo(200);
        assertThat(EventGenerator.statusCode(Category.BOT, Action.MONITOR)).isEqualTo(200);
    }

    @Test
    void someOptionalFieldsAreLeftEmptyLikeInRealLogs() {
        List<GeneratedEvent> events = generate(7, 2_000);

        assertThat(events).anyMatch(e -> e.userAgent() == null).anyMatch(e -> e.userAgent() != null);
        assertThat(events).anyMatch(e -> e.geoLocation() == null).anyMatch(e -> e.geoLocation() != null);
        assertThat(events).anyMatch(e -> e.policyId() == null);
    }

    /** No events, no time, no configuration, a bad configuration id, and three impossible wave shares. */
    @Test
    void rejectsSettingsThatMakeNoSense() {
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(0, Duration.ofMinutes(1), List.of(1L), 0.4));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ZERO, List.of(1L), 0.4));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ofMinutes(1), List.of(), 0.4));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ofMinutes(1), List.of(0L), 0.4));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ofMinutes(1), List.of(1L), 1.5));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ofMinutes(1), List.of(1L), -0.1));
        assertThatIllegalArgumentException().isThrownBy(() -> new GeneratorSettings(1, Duration.ofMinutes(1), List.of(1L), Double.NaN));
    }
}
