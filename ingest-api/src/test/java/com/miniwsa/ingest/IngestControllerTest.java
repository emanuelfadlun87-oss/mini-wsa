package com.miniwsa.ingest;

import com.miniwsa.domain.SecurityEvent;
import com.miniwsa.ingest.publish.EventPublishException;
import com.miniwsa.ingest.publish.EventPublisher;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests the HTTP layer (JSON in, status and JSON out) with the real validator and service,
 * but no server and no Kafka: the publisher is a mock.
 */
@WebMvcTest(IngestController.class)
@Import({IngestService.class, EventValidator.class, IngestConfig.class, IngestControllerTest.FixedClock.class})
class IngestControllerTest {

    static final Instant NOW = Instant.parse("2026-05-20T14:40:00Z");

    /** Replaces the real clock, so receivedAt is always {@link #NOW} and can be compared exactly. */
    @TestConfiguration
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    MockMvc mvc;

    // A fake that Mockito makes: it publishes nothing, and remembers how it was called.
    @MockitoBean
    EventPublisher publisher;

    /** The sample event from the assignment, with a configurable id and action. */
    static String event(String eventId, String action) {
        return """
                {
                  "eventId": "%s",
                  "timestamp": "2026-05-20T14:32:10Z",
                  "configId": 14227,
                  "policyId": "pol_web1",
                  "clientIp": "203.0.113.42",
                  "hostname": "www.example.com",
                  "path": "/api/v1/login",
                  "method": "POST",
                  "statusCode": 403,
                  "userAgent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                  "rule": {
                    "id": "950001",
                    "name": "SQL_INJECTION",
                    "message": "SQL Injection Attack Detected",
                    "severity": "CRITICAL",
                    "category": "INJECTION"
                  },
                  "action": "%s",
                  "geoLocation": { "country": "CN", "city": "Beijing" },
                  "requestSize": 1024,
                  "responseSize": 256
                }
                """.formatted(eventId, action);
    }

    static String array(String... events) {
        return "[" + String.join(",", events) + "]";
    }

    /** Sends the request through Spring's MVC code, without a network or a server. */
    ResultActions postIngest(String body) throws Exception {
        return mvc.perform(post("/v1/events/ingest").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** What the service gave to the (mocked) publisher. */
    @SuppressWarnings("unchecked")
    List<SecurityEvent> published() {
        ArgumentCaptor<List<SecurityEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(publisher).publish(captor.capture());
        return captor.getValue();
    }

    /** One JSON object, without the array around it. */
    @Test
    void acceptsSingleEvent() throws Exception {
        postIngest(event("evt-1", "DENY"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accepted").value(1))
                .andExpect(jsonPath("$.events[0].eventId").value("evt-1"))
                .andExpect(jsonPath("$.events[0].receivedAt").value("2026-05-20T14:40:00Z"))
                .andExpect(jsonPath("$.errors").doesNotExist());

        assertThat(published()).extracting(SecurityEvent::eventId).containsExactly("evt-1");
    }

    @Test
    void acceptsBatch() throws Exception {
        postIngest(array(event("evt-1", "DENY"), event("evt-2", "ALERT")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accepted").value(2))
                .andExpect(jsonPath("$.events[1].eventId").value("evt-2"));

        assertThat(published()).extracting(SecurityEvent::eventId).containsExactly("evt-1", "evt-2");
    }

    /** The default policy, ALL_OR_NOTHING: the valid event isn't published either. */
    @Test
    void rejectsWholeBatchIfOneEventIsInvalid() throws Exception {
        postIngest(array(event("evt-1", "DENY"), event("evt-2", "deny")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(1))
                .andExpect(jsonPath("$.errors[0].index").value(1))
                .andExpect(jsonPath("$.errors[0].eventId").value("evt-2"))
                .andExpect(jsonPath("$.errors[0].field").value("action"))
                .andExpect(jsonPath("$.errors[0].message").value("must be one of DENY, ALERT, MONITOR"));

        verify(publisher, never()).publish(any());
    }

    /** An error about the whole request has no index. */
    @Test
    void rejectsEmptyArray() throws Exception {
        postIngest("[]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("request must contain at least one event"))
                .andExpect(jsonPath("$.errors[0].index").doesNotExist());
    }

    @Test
    void acceptsExactlyMaxBatchSize() throws Exception {
        postIngest(array(Collections.nCopies(1000, event("evt-1", "DENY")).toArray(String[]::new)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accepted").value(1000));
    }

    @Test
    void rejectsMoreThanMaxBatchSizeWith413() throws Exception {
        postIngest(array(Collections.nCopies(1001, event("evt-1", "DENY")).toArray(String[]::new)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.errors[0].message").value("request may contain at most 1000 events, got 1001"));

        verify(publisher, never()).publish(any());
    }

    /** The JSON parser fails here, before our validation runs, but the client gets an error of the same shape. */
    @Test
    void reportsWrongTypeWithIndexAndField() throws Exception {
        String badConfigId = event("evt-2", "DENY").replace("\"configId\": 14227", "\"configId\": \"abc\"");

        postIngest(array(event("evt-1", "DENY"), badConfigId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].index").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("configId"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a number"));
    }

    @Test
    void rejectsMalformedJson() throws Exception {
        postIngest("{ not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message")
                        .value("request body must be a JSON event or an array of events"));
    }

    /** 415: Spring answers this one itself. */
    @Test
    void rejectsNonJsonContentType() throws Exception {
        mvc.perform(post("/v1/events/ingest").contentType(MediaType.TEXT_PLAIN).content(event("evt-1", "DENY")))
                .andExpect(status().isUnsupportedMediaType());
    }

    /** 503 and not 500: the request was fine, so the client should send it again later. */
    @Test
    void returns503WithRetryAfterWhenKafkaIsUnavailable() throws Exception {
        doThrow(new EventPublishException("could not send events to Kafka", null)).when(publisher).publish(any());

        postIngest(event("evt-1", "DENY"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(jsonPath("$.errors[0].message").value("events could not be stored right now, please retry"));
    }
}
