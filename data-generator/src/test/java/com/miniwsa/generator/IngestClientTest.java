package com.miniwsa.generator;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The client against a fake ingest API; waits are recorded, not slept. */
class IngestClientTest {

    private FakeIngestApi api;
    private final List<Duration> waits = new ArrayList<>();

    @BeforeEach
    void start() throws IOException {
        api = new FakeIngestApi();
    }

    @AfterEach
    void stop() {
        api.close();
    }

    /** The last argument is how the client waits: here it only writes the time down, so the tests are fast. */
    private IngestClient client(URI url) {
        return new IngestClient(HttpClient.newHttpClient(), url, waits::add);
    }

    @Test
    void postsTheBatchAsJsonToTheIngestPath() throws Exception {
        IngestClient client = client(api.url());

        client.send("[{\"eventId\":\"e1\"}]");

        assertThat(api.requests()).containsExactly(new FakeIngestApi.Request("POST", "/v1/events/ingest",
                "application/json", "[{\"eventId\":\"e1\"}]"));
        assertThat(client.retries()).isZero();
        assertThat(waits).isEmpty();
    }

    @Test
    void retriesA503AfterTheRetryAfterHeader() throws Exception {
        api.answer(503, Map.of("Retry-After", "5"), "{\"errors\":[]}");
        IngestClient client = client(api.url());

        client.send("[]");

        assertThat(api.requests()).hasSize(2);
        assertThat(waits).containsExactly(Duration.ofSeconds(5));
        assertThat(client.retries()).isEqualTo(1);
    }

    /** 1, 2, 4 seconds: an API in trouble gets more and more time. A Retry-After that isn't a number is ignored. */
    @Test
    void withoutRetryAfterWaitsLongerEachTime() throws Exception {
        api.answer(500, Map.of(), "");
        api.answer(502, Map.of(), "");
        api.answer(503, Map.of("Retry-After", "soon"), "");
        IngestClient client = client(api.url());

        client.send("[]");

        assertThat(api.requests()).hasSize(4);
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    @Test
    void givesUpAfterFiveAttemptsWhenTheApiIsUnreachable() throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort(); // closed again: nothing listens there
        }
        IngestClient client = client(URI.create("http://127.0.0.1:" + freePort));

        assertThatThrownBy(() -> client.send("[]"))
                .isInstanceOf(IngestClient.IngestException.class)
                .hasMessageContaining("could not reach")
                .hasMessageContaining("gave up after 5 attempts");
        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4),
                Duration.ofSeconds(8));
    }

    /** The same batch would be rejected again, so only temporary errors are worth a retry. */
    @Test
    void doesNotRetryARejectedBatchAndReportsTheApisAnswer() {
        api.answer(400, Map.of(), "{\"errors\":[{\"index\":0,\"field\":\"action\",\"message\":\"must be one of DENY, ALERT, MONITOR\"}]}");
        IngestClient client = client(api.url());

        assertThatThrownBy(() -> client.send("[]"))
                .isInstanceOf(IngestClient.IngestException.class)
                .hasMessageContaining("rejected a batch with 400")
                .hasMessageContaining("must be one of DENY, ALERT, MONITOR");
        assertThat(api.requests()).hasSize(1);
        assertThat(waits).isEmpty();
    }

    /** An hour becomes 30 seconds: the generator shouldn't look frozen. */
    @Test
    void aRetryAfterThatIsTooLongIsCappedAndANegativeOneIgnored() throws Exception {
        api.answer(503, Map.of("Retry-After", "3600"), "");
        api.answer(503, Map.of("Retry-After", "-1"), "");
        IngestClient client = client(api.url());

        client.send("[]");

        assertThat(waits).containsExactly(Duration.ofSeconds(30), Duration.ofSeconds(2));
    }
}
