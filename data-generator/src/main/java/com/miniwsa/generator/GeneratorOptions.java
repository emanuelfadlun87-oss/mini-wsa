package com.miniwsa.generator;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The command line, parsed: what to generate and where it goes. Options are {@code --name value}; anything unknown
 * or malformed is an {@link IllegalArgumentException} with a message for the user.
 *
 * @param settings  what to generate
 * @param seed      the random seed, or {@code null} for different events on every run
 * @param batchSize events per ingest request (and per file), 1 to {@value #MAX_BATCH_SIZE}
 * @param url       the ingest API's base URL
 * @param out       a directory to write batch files to instead of sending, or {@code null} to send
 */
public record GeneratorOptions(GeneratorSettings settings, Long seed, int batchSize, URI url, Path out) {

    /** The ingest API accepts at most 1,000 events per request (more is a 413). */
    public static final int MAX_BATCH_SIZE = 1_000;
    public static final int DEFAULT_BATCH_SIZE = 500;
    public static final URI DEFAULT_URL = URI.create("http://localhost:8080");

    public static final String USAGE = """
            Usage: java -jar data-generator.jar [options]

            Generates realistic security events, with attack waves, and sends them to the ingest API in batches
            (or writes the batches to files with --out).

              --count N         how many events (default 10000)
              --span DURATION   timestamps spread over this long, ending now: 30s, 10m, 1h (default 10m;
                                over 10m, a second run can send events older than the stream processor's
                                watermark, and those are dropped)
              --configs IDS     configuration ids, comma-separated (default 14227,14228,20001)
              --wave-share X    share of the events in attack waves, 0 to 1 (default 0.4)
              --seed N          the same seed gives the same events (default: random)
              --batch-size N    events per request or file, 1 to 1000 (default 500)
              --url URL         the ingest API (default http://localhost:8080)
              --out DIR         write batch-0001.json, ... to DIR instead of sending
              --help            show this help
            """;

    private static final Pattern DURATION = Pattern.compile("(\\d+)([smh])");

    public static GeneratorOptions parse(String... args) {
        // Start from the defaults; each option given replaces one of them.
        int count = GeneratorSettings.DEFAULT_COUNT;
        Duration span = GeneratorSettings.DEFAULT_SPAN;
        List<Long> configs = GeneratorSettings.DEFAULT_CONFIG_IDS;
        double waveShare = GeneratorSettings.DEFAULT_WAVE_SHARE;
        Long seed = null;
        int batchSize = DEFAULT_BATCH_SIZE;
        URI url = DEFAULT_URL;
        Path out = null;

        // Two by two: the name, then its value. If an option is given twice, the last one wins.
        for (int i = 0; i < args.length; i += 2) {
            String name = args[i];
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException(name + " needs a value");
            }
            String value = args[i + 1];
            switch (name) {
                case "--count" -> count = positiveInt(name, value);
                case "--span" -> span = duration(name, value);
                case "--configs" -> configs = configIds(name, value);
                case "--wave-share" -> waveShare = share(name, value);
                case "--seed" -> seed = number(name, value);
                case "--batch-size" -> batchSize = positiveInt(name, value);
                case "--url" -> url = url(name, value);
                case "--out" -> out = Path.of(value);
                default -> throw new IllegalArgumentException("unknown option " + name);
            }
        }
        if (batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("--batch-size must be at most " + MAX_BATCH_SIZE
                    + " (the ingest API's limit per request)");
        }
        return new GeneratorOptions(new GeneratorSettings(count, span, configs, waveShare), seed, batchSize, url, out);
    }

    public static boolean wantsHelp(String... args) {
        return Arrays.asList(args).contains("--help") || Arrays.asList(args).contains("-h");
    }

    private static int positiveInt(String name, String value) {
        try {
            int n = Integer.parseInt(value);
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException(name + " must be a whole number of at least 1, got " + value);
    }

    private static long number(String name, String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " must be a whole number, got " + value);
        }
    }

    private static Duration duration(String name, String value) {
        Matcher m = DURATION.matcher(value);
        if (!m.matches() || Long.parseLong(m.group(1)) == 0) {
            throw new IllegalArgumentException(name + " must be like 30s, 10m or 1h, got " + value);
        }
        long amount = Long.parseLong(m.group(1));
        return switch (m.group(2)) {
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            default -> Duration.ofHours(amount);
        };
    }

    private static List<Long> configIds(String name, String value) {
        List<Long> ids = new ArrayList<>();
        for (String part : value.split(",")) {
            try {
                long id = Long.parseLong(part.strip());
                if (id >= 1) {
                    ids.add(id);
                    continue;
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            throw new IllegalArgumentException(name + " must be positive numbers separated by commas, got " + value);
        }
        return ids;
    }

    private static double share(String name, String value) {
        try {
            double share = Double.parseDouble(value);
            if (share >= 0 && share <= 1) {
                return share;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw new IllegalArgumentException(name + " must be a number from 0 to 1, got " + value);
    }

    private static URI url(String name, String value) {
        try {
            URI uri = URI.create(value);
            if (("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null) {
                return uri;
            }
        } catch (IllegalArgumentException e) {
            // reported below
        }
        throw new IllegalArgumentException(name + " must be an http(s) URL like http://localhost:8080, got " + value);
    }
}
