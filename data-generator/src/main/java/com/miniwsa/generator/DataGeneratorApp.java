package com.miniwsa.generator;

import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

/**
 * The command-line entry point: parses the options, generates the events, then sends them to the ingest API batch by
 * batch, in timestamp order, or writes them to files. Prints progress and a summary, and exits with 0 on success,
 * 1 if the events couldn't be ingested or written, 2 for bad options.
 *
 * <pre>java -jar data-generator.jar --count 10000</pre>
 */
public final class DataGeneratorApp {

    static final int OK = 0;
    static final int FAILED = 1;
    static final int BAD_OPTIONS = 2;

    private DataGeneratorApp() {
    }

    public static void main(String[] args) {
        System.exit(run(args, Clock.systemUTC(), IngestClient::new, System.out, System.err));
    }

    /** Everything {@code main} does, with what it depends on passed in, so tests can run it without exiting. */
    static int run(String[] args, Clock clock, Function<URI, IngestClient> clients, PrintStream out,
                   PrintStream err) {
        if (GeneratorOptions.wantsHelp(args)) {
            out.print(GeneratorOptions.USAGE);
            return OK;
        }
        GeneratorOptions options;
        try {
            options = GeneratorOptions.parse(args);
        } catch (IllegalArgumentException e) {
            err.println("error: " + e.getMessage());
            err.println();
            err.print(GeneratorOptions.USAGE);
            return BAD_OPTIONS;
        }

        // A Random with the same seed gives the same numbers, so the same events. Without a seed, each run is different.
        Random random = options.seed() == null ? new Random() : new Random(options.seed());
        List<GeneratedEvent> events = new EventGenerator(random, clock).generate(options.settings());
        List<List<GeneratedEvent>> batches = batches(events, options.batchSize());

        try {
            // --out given: write files. Otherwise: send over HTTP.
            if (options.out() != null) {
                List<Path> files = BatchFileWriter.write(options.out(), batches);
                out.printf("Wrote %,d events in %d files to %s%n", events.size(), files.size(), options.out());
            } else {
                send(batches, events.size(), options, clients.apply(options.url()), clock, out);
            }
            return OK;
        } catch (IngestClient.IngestException | UncheckedIOException e) {
            err.println("error: " + e.getMessage());
            return FAILED;
        } catch (InterruptedException e) {
            // Catching the exception clears the "interrupted" mark; set it again for whoever runs after us.
            Thread.currentThread().interrupt();
            err.println("interrupted");
            return FAILED;
        }
    }

    private static void send(List<List<GeneratedEvent>> batches, int total, GeneratorOptions options,
                             IngestClient client, Clock clock, PrintStream out) throws InterruptedException {
        out.printf("Sending %,d events in %d batches to %s%n", total, batches.size(), options.url());
        long started = clock.millis();
        int sent = 0;
        for (int i = 0; i < batches.size(); i++) {
            client.send(Json.array(batches.get(i)));
            sent += batches.get(i).size();
            out.printf("  batch %d/%d: %,d events accepted%n", i + 1, batches.size(), sent);
        }
        Duration took = Duration.ofMillis(clock.millis() - started);
        out.printf("Sent %,d events in %d batches in %.1f s (%d retries)%n", sent, batches.size(),
                took.toMillis() / 1000.0, client.retries());
    }

    /** Consecutive slices of {@code size} events (the last one may be smaller), keeping the timestamp order. */
    static List<List<GeneratedEvent>> batches(List<GeneratedEvent> events, int size) {
        List<List<GeneratedEvent>> batches = new ArrayList<>();
        for (int from = 0; from < events.size(); from += size) {
            batches.add(events.subList(from, Math.min(from + size, events.size())));
        }
        return batches;
    }
}
