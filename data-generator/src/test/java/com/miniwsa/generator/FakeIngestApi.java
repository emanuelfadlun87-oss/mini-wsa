package com.miniwsa.generator;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/**
 * A stand-in for the ingest API on a random local port (the JDK's own small HTTP server): it records every request
 * and answers with the queued responses, then 201 once the queue is empty.
 */
final class FakeIngestApi implements AutoCloseable {

    /** An answer to give. */
    record Response(int status, Map<String, String> headers, String body) {
    }

    /** A request that came in, kept so a test can check it. */
    record Request(String method, String path, String contentType, String body) {
    }

    private final HttpServer server;
    private final Deque<Response> responses = new ArrayDeque<>();
    private final List<Request> requests = new ArrayList<>();

    /** Port 0 means any free port, so it never clashes with a running API. */
    FakeIngestApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Response response;
            // The server handles requests on its own thread while the test reads the lists on another.
            synchronized (this) {
                requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Content-Type"), body));
                response = responses.isEmpty() ? new Response(201, Map.of(), "{}") : responses.poll();
            }
            response.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(response.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    /** Where the client under test has to send its requests. */
    URI url() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** Queues an answer for the next request that has none yet. */
    synchronized void answer(int status, Map<String, String> headers, String body) {
        responses.add(new Response(status, headers, body));
    }

    /** All the requests so far, in order. */
    synchronized List<Request> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
