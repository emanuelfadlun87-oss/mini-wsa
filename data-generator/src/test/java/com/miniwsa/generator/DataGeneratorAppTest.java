package com.miniwsa.generator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole command line, run in-process against a fake ingest API (or a temporary directory). */
class DataGeneratorAppTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-05-20T14:32:10Z"), ZoneOffset.UTC);
    private static final ObjectMapper JSON = new ObjectMapper();

    private FakeIngestApi api;
    // What the program prints goes here instead of the console, so the tests can read it.
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @BeforeEach
    void start() throws IOException {
        api = new FakeIngestApi();
    }

    @AfterEach
    void stop() {
        api.close();
    }

    /**
     * Runs the command line like {@code main} does, but returns the exit code, keeps the output, and doesn't really
     * wait between retries.
     */
    private int run(String... args) {
        return DataGeneratorApp.run(args, CLOCK, url -> new IngestClient(HttpClient.newHttpClient(), url, d -> { }),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    /** 1,200 events in batches of 500: 500, 500 and the 200 that are left. */
    @Test
    void sendsEveryEventOnceInBatchesInTimestampOrder() throws Exception {
        int exit = run("--count", "1200", "--batch-size", "500", "--seed", "1", "--url", api.url().toString());

        assertThat(exit).isZero();
        List<JsonNode> events = new ArrayList<>();
        for (FakeIngestApi.Request request : api.requests()) {
            assertThat(request.path()).isEqualTo("/v1/events/ingest");
            JSON.readTree(request.body()).forEach(events::add);
        }
        assertThat(api.requests()).extracting(r -> JSON.readTree(r.body()).size()).containsExactly(500, 500, 200);
        assertThat(events).extracting(e -> e.path("eventId").asText()).doesNotHaveDuplicates().hasSize(1200);
        assertThat(events).extracting(e -> Instant.parse(e.path("timestamp").asText()))
                .isSortedAccordingTo(Instant::compareTo);
        assertThat(out.toString(StandardCharsets.UTF_8))
                .contains("Sending 1,200 events in 3 batches")
                .contains("batch 3/3: 1,200 events accepted")
                .contains("Sent 1,200 events in 3 batches")
                .contains("(0 retries)");
    }

    /** With --out nothing is sent, and each file can be used with curl. */
    @Test
    void writesBatchFilesThatAreRequestBodiesInsteadOfSending(@TempDir Path dir) throws Exception {
        int exit = run("--count", "1200", "--batch-size", "500", "--seed", "1", "--out", dir.toString());

        assertThat(exit).isZero();
        assertThat(api.requests()).isEmpty();
        List<Path> files;
        try (Stream<Path> listing = Files.list(dir)) {
            files = listing.sorted().toList();
        }
        assertThat(files).extracting(f -> f.getFileName().toString())
                .containsExactly("batch-0001.json", "batch-0002.json", "batch-0003.json");
        assertThat(files).extracting(f -> JSON.readTree(Files.readString(f)).size()).containsExactly(500, 500, 200);
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("Wrote 1,200 events in 3 files");
    }

    /** Even the event ids are equal, so a run can be repeated exactly. */
    @Test
    void theSameSeedSendsTheSameEvents() throws Exception {
        run("--count", "50", "--seed", "9", "--url", api.url().toString());
        run("--count", "50", "--seed", "9", "--url", api.url().toString());

        List<FakeIngestApi.Request> requests = api.requests();
        assertThat(requests).hasSize(2);
        assertThat(requests.get(0).body()).isEqualTo(requests.get(1).body());
    }

    /** A 400 means our events are wrong. Sending the rest would fail the same way. */
    @Test
    void stopsWithExitCode1WhenTheApiRejectsABatch() {
        api.answer(400, Map.of(), "{\"errors\":[{\"index\":3,\"field\":\"timestamp\",\"message\":\"is required\"}]}");

        int exit = run("--count", "1200", "--batch-size", "500", "--url", api.url().toString());

        assertThat(exit).isEqualTo(1);
        assertThat(api.requests()).hasSize(1); // no further batches after a rejected one
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("rejected a batch with 400").contains("is required");
    }

    /** 2 is the usual exit code for a mistake in the command line. */
    @Test
    void badOptionsGiveExitCode2AndTheUsage() {
        int exit = run("--count", "zero");

        assertThat(exit).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8))
                .contains("error: --count must be a whole number of at least 1, got zero")
                .contains("Usage: java -jar data-generator.jar");
        assertThat(api.requests()).isEmpty();
    }

    @Test
    void helpPrintsTheUsage() {
        assertThat(run("--help")).isZero();
        assertThat(out.toString(StandardCharsets.UTF_8)).contains("--wave-share X");
    }
}
