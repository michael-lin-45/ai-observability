package com.observability.service;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TraceGraphSpanProjectionTest {

    @Test
    void graphSemanticAttributesAreExposedSeparatelyFromOtelSpanKind() throws Exception {
        TraceQueryService service = new TraceQueryService(
                mock(SpanRepository.class),
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
        SpanEntity entity = new SpanEntity();
        entity.setSpanId("node-span");
        entity.setParentSpanId("run-span");
        entity.setOperationName("agent.graph.node extractParams");
        entity.setKind("INTERNAL");
        entity.setStartTime(Instant.parse("2026-08-25T03:21:44Z"));
        entity.setEndTime(Instant.parse("2026-08-25T03:21:44.310Z"));
        entity.setDurationMs(310L);
        entity.setAttributes("{"
                + "\"ai.span.kind\":\"GRAPH_NODE\","
                + "\"graph.id\":\"bank.transfer\","
                + "\"graph.run.id\":\"graph-run-91\","
                + "\"graph.node.id\":\"extractParams\","
                + "\"graph.node.outcome\":\"OK\"}");

        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);
        SpanNodeVO result = (SpanNodeVO) mapper.invoke(service, entity);

        assertThat(result.getKind()).isEqualTo("INTERNAL");
        assertThat(result.getSpanKind()).isEqualTo("GRAPH_NODE");
        assertThat(result.getGraphId()).isEqualTo("bank.transfer");
        assertThat(result.getGraphRunId()).isEqualTo("graph-run-91");
        assertThat(result.getNodeId()).isEqualTo("extractParams");
        assertThat(result.getOutcome()).isEqualTo("OK");
    }

    @Test
    void graphDetailKeepsRunNodeAndAtomicSpansInOneTree() {
        SpanRepository spans = mock(SpanRepository.class);
        SessionRepository sessions = mock(SessionRepository.class);
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc("trace-graph"))
                .thenReturn(List.of(
                        span("root", null, "POST /api/bank/chat", "SERVER", 0, 1400, "{}"),
                        span("run", "root", "Graph Run: bank", "INTERNAL", 20, 1360,
                                "{\"span.kind\":\"GRAPH_RUN\",\"graph.run.id\":\"run-1\"}"),
                        span("node", "run", "Node: route", "INTERNAL", 40, 500,
                                "{\"span.kind\":\"BUSINESS_NODE\",\"graph.node.id\":\"route\"}"),
                        span("llm", "node", "L0:qwen3-8b", "CLIENT", 60, 480,
                                "{\"span.kind\":\"SPRING_AI_CALL\"}")));
        when(turns.findByTraceId("trace-graph")).thenReturn(List.of());

        TraceQueryService service = new TraceQueryService(spans, sessions, turns,
                mock(RedisMetricsService.class), new ObjectMapper());
        TraceDetailVO result = service.getTraceDetail("trace-graph");

        assertThat(result.getSpanTree()).hasSize(1);
        assertThat(result.getSpanTree().get(0).getOperationName()).isEqualTo("POST /api/bank/chat");
        assertThat(result.getSpanTree().get(0).getChildren()).extracting(SpanNodeVO::getOperationName)
                .containsExactly("Graph Run: bank");
        assertThat(result.getSpanTree().get(0).getChildren().get(0).getChildren())
                .extracting(SpanNodeVO::getOperationName).containsExactly("Node: route");
    }

    private static SpanEntity span(String id, String parent, String operation, String kind,
                                   long startMs, long durationMs, String attributes) {
        SpanEntity entity = new SpanEntity();
        entity.setTraceId("trace-graph");
        entity.setSpanId(id);
        entity.setParentSpanId(parent);
        entity.setOperationName(operation);
        entity.setKind(kind);
        entity.setStartTime(Instant.ofEpochMilli(startMs));
        entity.setEndTime(Instant.ofEpochMilli(startMs + durationMs));
        entity.setDurationMs(durationMs);
        entity.setStatusCode("OK");
        entity.setAttributes(attributes);
        return entity;
    }
}
