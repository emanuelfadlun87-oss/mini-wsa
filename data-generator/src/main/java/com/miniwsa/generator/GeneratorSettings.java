package com.miniwsa.generator;

import java.time.Duration;
import java.util.List;

/**
 * What to generate.
 *
 * @param count     how many events in all
 * @param span      how far back the timestamps go: they're spread over {@code [now - span, now]}. The default, 10
 *                  minutes, matches the stream processor's watermark delay, so running the generator again never sends
 *                  events older than the watermark (they would be dropped)
 * @param configIds the configurations the events belong to
 * @param waveShare the share of the events that come in attack waves, from 0 (only background noise) to 1
 */
public record GeneratorSettings(int count, Duration span, List<Long> configIds, double waveShare) {

    public static final int DEFAULT_COUNT = 10_000;
    public static final Duration DEFAULT_SPAN = Duration.ofMinutes(10);
    public static final List<Long> DEFAULT_CONFIG_IDS = List.of(14227L, 14228L, 20001L);
    public static final double DEFAULT_WAVE_SHARE = 0.4;

    public GeneratorSettings {
        if (count < 1) {
            throw new IllegalArgumentException("count must be at least 1");
        }
        if (span == null || span.isNegative() || span.isZero()) {
            throw new IllegalArgumentException("span must be positive");
        }
        if (configIds == null || configIds.isEmpty() || configIds.stream().anyMatch(id -> id == null || id < 1)) {
            throw new IllegalArgumentException("configIds must be positive numbers, at least one");
        }
        if (!(waveShare >= 0 && waveShare <= 1)) {
            throw new IllegalArgumentException("waveShare must be between 0 and 1");
        }
        configIds = List.copyOf(configIds);
    }

    public static GeneratorSettings defaults() {
        return new GeneratorSettings(DEFAULT_COUNT, DEFAULT_SPAN, DEFAULT_CONFIG_IDS, DEFAULT_WAVE_SHARE);
    }
}
