package com.miniwsa.generator;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/**
 * Sends one batch (a JSON array) to {@code POST /v1/events/ingest} and waits for the answer.
 *
 * <ul>
 *   <li><b>201</b>: done.</li>
 *   <li><b>503, another 5xx, or no connection</b>: retried, up to {@value #MAX_ATTEMPTS} attempts, waiting as long as
 *       the {@code Retry-After} header says, else 1, 2, 4, 8 s. Retrying is safe: a batch that was partly sent before
 *       the failure is sent again, and the stream processor drops the duplicates by {@code eventId}.</li>
 *   <li><b>400, 413 or another 4xx</b>: not retried, since the same request would fail again. It means the generator
 *       made a bad event, a bug, so it stops with the API's answer.</li>
 * </ul>
 */
public class IngestClient {

    static final String INGEST_PATH = "/v1/events/ingest";
    static final int MAX_ATTEMPTS = 5;
    private static final Duration MAX_WAIT = Duration.ofSeconds(30);

    /** Waiting between attempts, replaceable so tests don't really sleep. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final HttpClient http;
    private final URI ingestUri;
    private final Sleeper sleeper;
    private int retries;

    public IngestClient(URI baseUrl) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), baseUrl,
                d -> Thread.sleep(d.toMillis()));
    }

    IngestClient(HttpClient http, URI baseUrl, Sleeper sleeper) {
        this.http = http;
        this.ingestUri = baseUrl.resolve(INGEST_PATH);
        this.sleeper = sleeper;
    }

    /** Sends one batch, retrying as described above; throws {@link IngestException} once it gives up. */
    public void send(String jsonArray) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(ingestUri)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(jsonArray))
                .build();
        // No end condition here: the loop ends by returning (201) or by throwing (rejected, or too many attempts).
        for (int attempt = 1; ; attempt++) {
            String failure;
            Optional<Duration> retryAfter = Optional.empty();
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status == 201) {
                    return;
                }
                // Below 500 the problem is in our request: sending it again can't help.
                if (status < 500) {
                    throw new IngestException("the ingest API rejected a batch with " + status + ": " + response.body());
                }
                failure = "the ingest API answered " + status;
                retryAfter = retryAfter(response);
            } catch (IOException e) {
                failure = "could not reach " + ingestUri + " (" + e.getClass().getSimpleName() + ")";
            }
            if (attempt == MAX_ATTEMPTS) {
                throw new IngestException(failure + "; gave up after " + MAX_ATTEMPTS + " attempts");
            }
            retries++;
            // 1L << n is 2 to the power of n: waits of 1, 2, 4 and 8 seconds, so a struggling server
            // gets more and more rest.
            sleeper.sleep(retryAfter.orElse(Duration.ofSeconds(1L << (attempt - 1))));
        }
    }

    /** How many times a request was retried, over all batches. */
    public int retries() {
        return retries;
    }

    /** {@code Retry-After} in seconds (the form our API sends); anything else is ignored. */
    private static Optional<Duration> retryAfter(HttpResponse<?> response) {
        return response.headers().firstValue("Retry-After").flatMap(value -> {
            try {
                long seconds = Long.parseLong(value.strip());
                if (seconds < 0) {
                    return Optional.empty();
                }
                return Optional.of(seconds > MAX_WAIT.toSeconds() ? MAX_WAIT : Duration.ofSeconds(seconds));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        });
    }

    /** The batch could not be ingested. */
    public static class IngestException extends RuntimeException {
        public IngestException(String message) {
            super(message);
        }
    }
}
