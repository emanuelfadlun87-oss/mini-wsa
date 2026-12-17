package com.miniwsa.api.ingest;

import com.miniwsa.api.ingest.publish.EventPublisher;
import com.miniwsa.domain.SecurityEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static com.miniwsa.api.ingest.IngestControllerTest.array;
import static com.miniwsa.api.ingest.IngestControllerTest.event;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The same endpoint with {@code batch-policy: PARTIAL}.
 */
@WebMvcTest(controllers = IngestController.class, properties = "mini-wsa.ingest.batch-policy=PARTIAL")
@Import({IngestService.class, EventValidator.class, IngestConfig.class, IngestControllerTest.FixedClock.class})
class IngestControllerPartialTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    EventPublisher publisher;

    @Test
    @SuppressWarnings("unchecked")
    void acceptsValidEventsAndReportsInvalidOnes() throws Exception {
        mvc.perform(post("/v1/events/ingest").contentType(MediaType.APPLICATION_JSON)
                        .content(array(event("evt-1", "DENY"), event("evt-2", "deny"), event("evt-3", "MONITOR"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accepted").value(2))
                .andExpect(jsonPath("$.events[0].eventId").value("evt-1"))
                .andExpect(jsonPath("$.events[1].eventId").value("evt-3"))
                .andExpect(jsonPath("$.errors[0].index").value(1))
                .andExpect(jsonPath("$.errors[0].field").value("action"));

        ArgumentCaptor<List<SecurityEvent>> captor = ArgumentCaptor.forClass(List.class);
        verify(publisher).publish(captor.capture());
        assertThat(captor.getValue()).extracting(SecurityEvent::eventId).containsExactly("evt-1", "evt-3");
    }

    @Test
    void rejectsBatchWhenNoEventIsValid() throws Exception {
        mvc.perform(post("/v1/events/ingest").contentType(MediaType.APPLICATION_JSON)
                        .content(array(event("evt-1", "deny"), event("evt-2", "deny"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(2));

        verify(publisher, never()).publish(any());
    }
}
