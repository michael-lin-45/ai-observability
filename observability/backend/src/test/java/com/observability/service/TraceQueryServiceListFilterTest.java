package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TraceQueryServiceListFilterTest {

    private static final String FULL_ID = "b8eb598e7dfd75e9b930742331acbe42";
    private static final Instant T0 = Instant.parse("2026-09-07T11:58:53Z");

    private SpanRepository spanRepository;
    private TraceQueryService svc;

    @BeforeEach
    void setUp() {
        spanRepository = mock(SpanRepository.class);
        svc = new TraceQueryService(
                spanRepository,
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
    }

    @Test
    void sanitizeStripsEllipsisAndNonHex() {
        assertEquals("b8eb598e7dfd75e9b93",
                TraceQueryService.sanitizeTraceIdQuery("b8eb598e7dfd75e9b93..."));
        assertEquals("b8eb598e7dfd75e9b93",
                TraceQueryService.sanitizeTraceIdQuery("  b8eb598e7dfd75e9b93… "));
    }

    @Test
    void listByExactTraceIdSkipsBusinessWindow() {
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findByTraceIdOrderByStartTimeAsc(FULL_ID)).thenReturn(spans);
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, FULL_ID, null, 50, 0, 10);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        verify(spanRepository, never()).findBusinessTraceIdsSince(any(), anyInt());
    }

    @Test
    void listByTraceIdPrefixResolvesFullId() {
        String prefix = "b8eb598e7dfd75e9b93";
        List<SpanEntity> spans = businessSpans(FULL_ID);
        when(spanRepository.findByTraceIdOrderByStartTimeAsc(prefix)).thenReturn(List.of());
        when(spanRepository.findTraceIdsByPrefix(prefix, 50)).thenReturn(List.of(FULL_ID));
        when(spanRepository.findByTraceIdIn(List.of(FULL_ID))).thenReturn(spans);

        Map<String, Object> page = svc.listTracesPaginated(
                Instant.now(), null, null, null, null, prefix + "...", null, 50, 0, 10);

        @SuppressWarnings("unchecked")
        List<TraceListVO> content = (List<TraceListVO>) page.get("content");
        assertEquals(1, content.size());
        assertEquals(FULL_ID, content.get(0).getTraceId());
        assertTrue(content.get(0).getIntent().contains("WEALTH"));
    }

    private static List<SpanEntity> businessSpans(String traceId) {
        return List.of(
                span(traceId, "http", null, "SERVER", "HTTP POST /api/bank/chat", 0, 1200, null),
                span(traceId, "l0", "http", "INTERNAL", "L0-DomainRouter", 10, 40,
                        "{\"intent\":\"WEALTH\",\"routing.mode\":\"deterministic\"}"),
                span(traceId, "g", "http", "INTERNAL", "agent.graph.run WealthInterpretGraph", 80, 1000, null)
        );
    }

    private static SpanEntity span(String traceId, String id, String parent, String kind, String op,
                                   long startOffMs, long durMs, String attributesJson) {
        SpanEntity e = new SpanEntity();
        e.setTraceId(traceId);
        e.setSpanId(id);
        e.setParentSpanId(parent);
        e.setKind(kind);
        e.setOperationName(op);
        e.setStartTime(T0.plusMillis(startOffMs));
        e.setEndTime(T0.plusMillis(startOffMs + durMs));
        e.setDurationMs(durMs);
        e.setStatusCode("OK");
        e.setAttributes(attributesJson);
        return e;
    }
}
