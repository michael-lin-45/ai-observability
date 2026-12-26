package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CreditCardTraceBusinessProjectionTest {
    private static final String SYSTEM = "credit-card-jiuwen-java";
    private static final String GATEWAY = "card-gateway";
    private static final String TRACE = "credit-trace";
    private static final String SESSION = "credit-session";
    private static final String TURN = "credit-turn";
    private static final Instant AT = Instant.parse("2026-12-25T03:24:10Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final SpanRepository spans = mock(SpanRepository.class);
    private final SessionFactEventRepository facts = mock(SessionFactEventRepository.class);
    private final SessionTurnRepository turns = mock(SessionTurnRepository.class);
    private final SystemDirectory directory = mock(SystemDirectory.class);
    private final TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class),
            turns, mock(RedisMetricsService.class), mapper);

    @BeforeEach
    void configure() {
        when(directory.systems()).thenReturn(List.of(new RegisteredSystem(
                SYSTEM, "openjiuwen-v1", Set.of(GATEWAY), "demo", "ACTIVE")));
        when(directory.systemKeyForProducer(GATEWAY)).thenReturn(Optional.of(SYSTEM));
        ReflectionTestUtils.setField(service, "systemDirectory", directory);
        ReflectionTestUtils.setField(service, "creditCardBusinessProjection",
                new CreditCardTraceBusinessProjection(directory, facts, turns, mapper));
    }

    @ParameterizedTest
    @ValueSource(strings = {"CARD_RIGHTS_QUERY", "LOCAL_DEAL", "MARKETING_RECOMMEND", "POINTS_MALL_EXTRACT"})
    void completedTurnKeepsTechnicalFailureAndIts502(String intent) {
        var llm = span("model", "root", "business-service", "llm:chat", "INTERNAL", "ERROR", "{}");
        var http = span("http", "model", "business-service", "POST", "CLIENT", "ERROR",
                "{\"http.response.status_code\":\"502\"}");
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root("OK", intent), llm, http));
        persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, TURN);
        var detail = detail();
        assertThat(detail.getBusinessStatus()).isEqualTo("COMPLETED");
        assertThat(detail.getBusinessStatusSource()).isEqualTo("EXACT_SESSION_TURN");
        assertThat(detail.getStatusCode()).isEqualTo("ERROR");
        assertThat(detail.getCollectedSpans()).filteredOn(s -> "http".equals(s.getSpanId())).singleElement()
                .satisfies(s -> {
                    assertThat(s.getStatusCode()).isEqualTo("ERROR");
                    assertThat(s.getAttributes()).containsEntry("http.response.status_code", "502");
                });
        assertThat(detail.getInputText()).isNotEqualTo("private session input");
    }

    @Test
    void streamUsesTheSameExactTerminalButOtherSuffixesDoNot() {
        var gateway = root("OK", "LOCAL_DEAL");
        gateway.setOperationName("POST /api/bank/chat/stream");
        gateway.setAttributes(gateway.getAttributes().replace("/api/bank/chat", "/api/bank/chat/stream"));
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(gateway));
        persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, TURN);
        assertThat(detail().getBusinessStatus()).isEqualTo("COMPLETED");
        gateway.setOperationName("POST /api/bank/chat/other");
        assertThat(detail().getBusinessStatus()).isNotEqualTo("COMPLETED");
    }

    @Test
    void failureAndCancellationUseThePersistedTerminal() {
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root("OK", "POINTS_MALL_EXTRACT")));
        persisted("TURN_FAILED", "FAILED", GATEWAY, TURN);
        assertThat(detail().getBusinessStatus()).isEqualTo("FAILED");
        assertThat(detail().getStatusCode()).isEqualTo("OK");
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root("ERROR", "LOCAL_DEAL")));
        persisted("TURN_FAILED", "FAILED", GATEWAY, TURN);
        assertThat(detail().getBusinessStatus()).isEqualTo("FAILED");
        assertThat(detail().getStatusCode()).isEqualTo("ERROR");
        persisted("SESSION_CANCELLED", "CANCELLED", GATEWAY, TURN);
        assertThat(detail().getBusinessStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void wrongProducerOrTurnDoesNotSupplyTheTerminal() {
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root("OK", "POINTS_MALL_EXTRACT")));
        persisted("TURN_COMPLETED", "COMPLETED", "another-producer", TURN);
        waiting();
        persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, "another-turn");
        waiting();
    }

    @Test
    void willNotGuessFromTheRootOrCrossAnAmbiguousBoundary() {
        var root = root("OK", "POINTS_MALL_EXTRACT");
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root));
        waiting();
        persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, TURN);
        var duplicate = span("duplicate", null, GATEWAY, "POST /api/bank/chat", "SERVER", "OK", root.getAttributes());
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root, duplicate));
        waiting();
        duplicate.setParentSpanId("root");
        duplicate.setAttributes("{\"session_id\":\"different\"}");
        waiting();
        duplicate.setSystemKey("foreign-system");
        assertThat(service.findTraceDetailForRead(TRACE, new SystemQueryScope(null, Set.of(SYSTEM))).detail()).isNull();
    }

    @Test
    void duplicateTerminalFactsAndUnregisteredGatewayFailClosed() {
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(List.of(root("OK", "POINTS_MALL_EXTRACT")));
        var complete = persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, TURN);
        var fail = event("failed-event", "TURN_FAILED", "FAILED", GATEWAY, TURN);
        when(facts.findByTraceIdAndSystemKey(TRACE, SYSTEM)).thenReturn(List.of(complete, fail));
        waiting();
        persisted("TURN_COMPLETED", "COMPLETED", GATEWAY, TURN);
        when(directory.systemKeyForProducer(GATEWAY)).thenReturn(Optional.empty());
        waiting();
    }

    private com.observability.dto.TraceDetailVO detail() {
        return service.findTraceDetailForRead(TRACE, new SystemQueryScope(null, Set.of(SYSTEM))).detail();
    }

    private void waiting() {
        var detail = detail();
        assertThat(detail.getBusinessStatus()).isEqualTo("UNKNOWN");
        assertThat(detail.getBusinessStatusSource()).isEqualTo("WAITING_SOURCE");
    }

    private SessionFactEvent persisted(String event, String status, String producer, String turnId) {
        var fact = event("terminal", event, status, producer, turnId);
        when(facts.findByTraceIdAndSystemKey(TRACE, SYSTEM)).thenReturn(List.of(fact));
        when(turns.findBySystemKeyAndProducerAndSessionIdAndTraceId(SYSTEM, GATEWAY, SESSION, TRACE))
                .thenReturn(List.of(SessionTurn.builder().systemKey(SYSTEM).producer(GATEWAY).sessionId(SESSION)
                        .traceId(TRACE).turnId(TURN).sequenceNo(2L).status(status.toLowerCase(java.util.Locale.ROOT))
                        .userMessage("private session input").build()));
        return fact;
    }

    private SessionFactEvent event(String id, String type, String status, String producer, String turnId) {
        var fact = new SessionFactEvent(new SessionEventIngestRequest(
                "1.0", id, type, AT, producer, SESSION, turnId, 2, TRACE, null, null, null,
                status, null, Map.of()), "{}", AT);
        fact.assignSystemKey(SYSTEM);
        return fact;
    }

    private SpanEntity root(String status, String intent) {
        return span("root", null, GATEWAY, "POST /api/bank/chat", "SERVER", status,
                "{\"session.id\":\"" + SESSION + "\",\"turn.id\":\"" + TURN
                        + "\",\"http.request.method\":\"POST\",\"url.path\":\"/api/bank/chat\",\"intent\":\"" + intent + "\"}");
    }

    private SpanEntity span(String id, String parent, String service, String operation,
                            String kind, String status, String attributes) {
        var span = new SpanEntity();
        span.setSpanId(id);
        span.setParentSpanId(parent);
        span.setTraceId(TRACE);
        span.setSystemKey(SYSTEM);
        span.setServiceName(service);
        span.setOperationName(operation);
        span.setKind(kind);
        span.setStatusCode(status);
        span.setStartTime(parent == null ? AT : AT.plusMillis(3));
        span.setEndTime(AT.plusMillis(10));
        span.setDurationMs(10L);
        span.setAttributes(attributes);
        return span;
    }
}
