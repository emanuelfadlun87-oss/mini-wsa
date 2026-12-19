package com.miniwsa.generator;

import com.miniwsa.domain.enrichment.RepeatOffenderWindow;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Attack waves: bursts from one IP hitting the same path. Wave sources come from the documentation ranges and
 * background sources from elsewhere, so a test can tell which events belong to a wave by their IP.
 */
class AttackWaveTest {

    private static final Instant NOW = Instant.parse("2026-05-20T14:32:10Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    /** A fixed seed and a fixed clock: the same "random" events in every run, so the test can't fail by chance. */
    private static List<GeneratedEvent> generate(long seed, int count, double waveShare) {
        return new EventGenerator(new Random(seed), CLOCK)
                .generate(new GeneratorSettings(count, Duration.ofMinutes(10), List.of(14227L, 14228L, 20001L), waveShare));
    }

    private static boolean isAttacker(String ip) {
        return Catalog.ATTACKER_PREFIXES.stream().anyMatch(ip::startsWith);
    }

    /** The events of each wave, by attacker IP: every wave has an IP of its own. */
    private static Map<String, List<GeneratedEvent>> waves(List<GeneratedEvent> events) {
        return events.stream().filter(e -> isAttacker(e.clientIp()))
                .collect(Collectors.groupingBy(GeneratedEvent::clientIp));
    }

    @Test
    void theRequestedShareOfEventsComesInWaves() {
        List<GeneratedEvent> events = generate(1, 10_000, 0.4);

        assertThat(events).hasSize(10_000);
        assertThat(events.stream().filter(e -> isAttacker(e.clientIp())).count()).isEqualTo(4_000);
    }

    /** One attacker does one thing, as a real script would. */
    @Test
    void aWaveIsOneSourceHittingOneTargetWithOneRule() {
        Map<String, List<GeneratedEvent>> waves = waves(generate(2, 10_000, 0.4));

        assertThat(waves).hasSizeGreaterThan(10);
        waves.forEach((ip, wave) -> {
            assertThat(wave).extracting(GeneratedEvent::path).as(ip).containsOnly(wave.getFirst().path());
            assertThat(wave).extracting(GeneratedEvent::method).as(ip).containsOnly(wave.getFirst().method());
            assertThat(wave).extracting(e -> e.rule().id()).as(ip).containsOnly(wave.getFirst().rule().id());
            assertThat(wave).extracting(GeneratedEvent::configId).as(ip).containsOnly(wave.getFirst().configId());
            assertThat(wave).extracting(GeneratedEvent::hostname).as(ip).containsOnly(wave.getFirst().hostname());
            assertThat(wave).extracting(GeneratedEvent::action).as(ip).containsOnly(wave.getFirst().action());
        });
    }

    @Test
    void aWaveIsABurstOfAtLeast20EventsWithinTwoMinutes() {
        Map<String, List<GeneratedEvent>> waves = waves(generate(3, 10_000, 0.4));

        // every wave but the last one, which takes whatever events are left
        long fullWaves = waves.values().stream().filter(w -> w.size() >= EventGenerator.WAVE_MIN_EVENTS).count();
        assertThat(fullWaves).isGreaterThanOrEqualTo(waves.size() - 1);
        waves.forEach((ip, wave) -> {
            assertThat(wave.size()).as(ip).isLessThanOrEqualTo(EventGenerator.WAVE_MAX_EVENTS);
            Instant first = wave.stream().map(GeneratedEvent::timestamp).min(Comparator.naturalOrder()).orElseThrow();
            Instant last = wave.stream().map(GeneratedEvent::timestamp).max(Comparator.naturalOrder()).orElseThrow();
            assertThat(Duration.between(first, last)).as(ip).isLessThanOrEqualTo(EventGenerator.WAVE_MAX_DURATION);
            assertThat(first).as(ip).isAfterOrEqualTo(NOW.minus(Duration.ofMinutes(10)));
            assertThat(last).as(ip).isBeforeOrEqualTo(NOW);
        });
    }

    /**
     * The point of the waves: run the events through the same repeat-offender rule the stream processor uses, and
     * the bonus goes to wave events, almost never to background noise.
     */
    @Test
    void waveEventsGetTheRepeatOffenderBonusAndBackgroundEventsRarelyDo() {
        List<GeneratedEvent> events = generate(4, 10_000, 0.4); // already in timestamp order
        Map<String, RepeatOffenderWindow> windows = new HashMap<>();
        int waveEvents = 0, waveBonus = 0, backgroundEvents = 0, backgroundBonus = 0;
        for (GeneratedEvent e : events) {
            boolean bonus = windows.computeIfAbsent(e.clientIp(), ip -> new RepeatOffenderWindow())
                    .checkAndRecord(e.timestamp());
            if (isAttacker(e.clientIp())) {
                waveEvents++;
                waveBonus += bonus ? 1 : 0;
            } else {
                backgroundEvents++;
                backgroundBonus += bonus ? 1 : 0;
            }
        }

        // all but the first 6 events of each wave
        assertThat((double) waveBonus / waveEvents).isGreaterThan(0.8);
        assertThat((double) backgroundBonus / backgroundEvents).isLessThan(0.01);
    }

    /** What the summary endpoint will show: the attackers are at the top, not the noise. */
    @Test
    void waveSourcesLeadTheTopAttackers() {
        List<GeneratedEvent> events = generate(5, 10_000, 0.4);

        List<String> top10 = events.stream().collect(Collectors.groupingBy(GeneratedEvent::clientIp, Collectors.counting()))
                .entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(10).map(Map.Entry::getKey).toList();

        assertThat(top10).allMatch(AttackWaveTest::isAttacker);
    }

    @Test
    void aShareOf0GivesOnlyBackgroundAnd1OnlyWaves() {
        assertThat(generate(6, 2_000, 0)).noneMatch(e -> isAttacker(e.clientIp()));
        assertThat(generate(7, 2_000, 1)).allMatch(e -> isAttacker(e.clientIp()));
    }

    /** 10 seconds is less than a wave normally takes, so the waves must be shortened to fit. */
    @Test
    void aSpanShorterThanAWaveStillKeepsEveryEventInside() {
        List<GeneratedEvent> events = new EventGenerator(new Random(8), CLOCK)
                .generate(new GeneratorSettings(500, Duration.ofSeconds(10), List.of(1L), 1));

        assertThat(events).hasSize(500).allMatch(e -> !e.timestamp().isBefore(NOW.minusSeconds(10))
                && !e.timestamp().isAfter(NOW));
    }
}
