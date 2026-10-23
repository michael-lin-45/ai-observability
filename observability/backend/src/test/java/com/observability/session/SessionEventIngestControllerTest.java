package com.observability.session;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SessionEventIngestControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private SessionEventIngestService ingestService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ingestService = mock(SessionEventIngestService.class);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new SessionEventIngestController(ingestService, new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()))
                .build();
    }

    @Test
    void acceptedEventUsesTheVersionedEndpointAndContractResponse() throws Exception {
        when(ingestService.ingest(any())).thenReturn(new SessionEventIngestResult(
                SessionEventIngestOutcome.ACCEPTED,
                "event-http",
                null));

        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Idempotency-Key", "mobile-ai-bank-agent:event-http")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(event())))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_ACCEPTED"))
                .andExpect(jsonPath("$.data.event_id").value("event-http"))
                .andExpect(jsonPath("$.data.ingest_status").value("ACCEPTED"));
    }

    @Test
    void unsupportedSchemaReturnsUnprocessableEntityAfterQuarantine() throws Exception {
        when(ingestService.ingest(any())).thenReturn(new SessionEventIngestResult(
                SessionEventIngestOutcome.UNSUPPORTED_SCHEMA,
                "event-http",
                "UNSUPPORTED_SCHEMA"));

        mockMvc.perform(post("/api/v1/sessions/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(event())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_UNSUPPORTED_SCHEMA"));
    }

    @Test
    void rootCancelHeaderUsesTheCancelAwareIngestPath() throws Exception {
        when(ingestService.ingest(any(), eq(true))).thenReturn(new SessionEventIngestResult(
                SessionEventIngestOutcome.ACCEPTED, "event-http", null));

        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Idempotency-Key", "mobile-ai-bank-agent:event-http")
                        .header("X-OpenJiuwen-Root-Cancel", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(event())))
                .andExpect(status().isAccepted());

        verify(ingestService).ingest(any(), eq(true));
    }

    @Test
    void conflictingEventReturnsHttp409() throws Exception {
        when(ingestService.ingest(any())).thenReturn(new SessionEventIngestResult(
                SessionEventIngestOutcome.EVENT_CONFLICT, "event-http", "EVENT_CONFLICT"));

        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Idempotency-Key", "mobile-ai-bank-agent:event-http")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(event())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_CONFLICT"));
    }

    @Test
    void mismatchedIdempotencyKeyIsRejectedBeforeIngest() throws Exception {
        mockMvc.perform(post("/api/v1/sessions/events")
                        .header("Idempotency-Key", "wrong:event")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(event())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SESSION_EVENT_INVALID_IDEMPOTENCY_KEY"));
    }

    private SessionEventIngestRequest event() {
        return new SessionEventIngestRequest(
                "1.0",
                "event-http",
                "TURN_COMPLETED",
                Instant.parse("2026-08-25T03:21:45Z"),
                "mobile-ai-bank-agent",
                "session-http",
                "turn-http",
                1,
                "4bf92f3577b34da6a3ce929d0e0e4736",
                "graph-run-http",
                null,
                "bank.transfer",
                "COMPLETED",
                null,
                Map.of("intent", "transfer"));
    }
}
