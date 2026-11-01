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
    void explicitAllZeroParentRootWinsOverEarlierTechnicalOrphan() {
        var orphan = span("client", "missing", "GET model", "CLIENT", 0, 100, "{}");
        var root = span("root", "0000000000000000", "Graph Run", "INTERNAL", 10, 200, "{}");
        var detail = durationDetail(List.of(orphan, root));
        assertThat(detail.getTotalDurationMs()).isEqualTo(200L);
        assertThat(detail.getDurationReason()).isEqualTo("ROOT_DURATION");
    }

    @Test
    void completeZeroBusinessWindowAtEpochZeroIsAnAvailableEnvelope() {
        var business = span("business", "missing", "L1:business", "INTERNAL", 0, 0, "{}");
        var detail = durationDetail(List.of(business));
        assertThat(detail.getTotalDurationMs()).isEqualTo(0L);
        assertThat(detail.getDurationReason()).isEqualTo("BUSINESS_ENVELOPE");
    }

    @Test
    void orphanTechnicalSpanDoesNotBecomeRootMeasurement() {
        var orphan = span("client", "missing", "GET model", "CLIENT", 20, 100, "{}");
        var detail = durationDetail(List.of(orphan));
        assertThat(detail.getTotalDurationMs()).isNull();
        assertThat(detail.getDurationReason()).isEqualTo("WAITING_SOURCE");
    }

    @Test
    void validZeroRootIsNotReplacedByPositiveTechnicalChild() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, 0, "{}");
        var child = span("client", "root", "GET model", "CLIENT", 10, 100, "{}");
        var detail = durationDetail(List.of(root, child));
        assertThat(detail.getTotalDurationMs()).isEqualTo(0L);
        assertThat(detail.getCollectedSpans().get(0).getDurationMs()).isEqualTo(0L);
    }

    @Test
    void missingRootIsNotFilledFromPositiveTechnicalChild() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, 10, "{}");
        root.setDurationMs(null); root.setEndTime(null);
        var child = span("client", "root", "GET model", "CLIENT", 10, 100, "{}");
        var detail = durationDetail(List.of(root, child));
        assertThat(detail.getTotalDurationMs()).isNull();
        assertThat(root.getDurationMs()).isNull();
        assertThat(root.getEndTime()).isNull();
        assertThat(detail.getDurationReason()).isEqualTo("WAITING_SOURCE");
    }

    @Test
    void incompleteBusinessWindowsCannotBeSplicedIntoAnEnvelope() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, -10, "{}");
        root.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var a = span("a", "root", "L1:A", "INTERNAL", 20, 100, "{}");
        a.setEndTime(null);
        var b = span("b", "root", "L1:B", "INTERNAL", 1020, 100, "{}");
        b.setStartTime(null);
        var detail = durationDetail(List.of(root, a, b));
        assertThat(detail.getTotalDurationMs()).isNull();
        assertThat(detail.getDurationReason()).isEqualTo("CLOCK_SKEW");
    }

    @Test
    void unavailableE2eIsNotZeroAndRetainsRawSkew() {
        var root = span("root", null, "Graph Run", "INTERNAL", 1000, -1000, "{}");
        root.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var detail = durationDetail(List.of(root));
        assertThat(detail.getTotalDurationMs()).isNull();
        assertThat(detail.getDurationMs()).isNull();
        assertThat(new ObjectMapper().valueToTree(detail).path("durationStatus").asText()).isEqualTo("UNAVAILABLE");
        assertThat(new ObjectMapper().valueToTree(detail).path("durationReason").asText()).isEqualTo("CLOCK_SKEW");
        assertThat(detail.getCollectedSpans().get(0).getDurationMs()).isEqualTo(-1000L);
    }

    @Test
    void validZeroRootIsAvailableEvenWithSkewedChild() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, 0, "{}");
        var child = span("bad", "root", "L1:bad", "INTERNAL", 0, -10, "{}");
        child.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var detail = durationDetail(List.of(root, child));
        assertThat(detail.getTotalDurationMs()).isEqualTo(0L);
        assertThat(new ObjectMapper().valueToTree(detail).path("durationStatus").asText()).isEqualTo("AVAILABLE");
    }

    @Test
    void skewedRootCanUseOnlyValidBusinessEnvelope() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, -10, "{}");
        root.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var child = span("ok", "root", "L1:business", "INTERNAL", 20, 100, "{}");
        var bad = span("bad", "root", "L2:bad", "INTERNAL", -500, -10, "{}");
        bad.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var detail = durationDetail(List.of(root, child, bad));
        assertThat(detail.getTotalDurationMs()).isEqualTo(100L);
        assertThat(detail.getDurationMs()).isEqualTo(100L);
        assertThat(new ObjectMapper().valueToTree(detail).path("durationReason").asText()).isEqualTo("BUSINESS_ENVELOPE");
    }

    private TraceDetailVO durationDetail(List<SpanEntity> rows) {
        var spans = mock(SpanRepository.class);
        var turns = mock(SessionTurnRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc("duration-trace")).thenReturn(rows);
        when(turns.findByTraceId("duration-trace")).thenReturn(List.of());
        return new TraceQueryService(spans, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper()).getTraceDetail("duration-trace");
    }

    @Test
    void noSourceDurationRemainsUnavailableInsteadOfZero() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, 10, "{}");
        root.setDurationMs(null); root.setEndTime(null);
        var detail = durationDetail(List.of(root));
        assertThat(detail.getTotalDurationMs()).isNull();
        assertThat(detail.getDurationReason()).isEqualTo("WAITING_SOURCE");
        assertThat(detail.getDurationStatus()).isEqualTo("UNAVAILABLE");
    }

    @Test
    void validRootMeasurementIsNotDiscardedBecauseOneChildHasSkew() {
        var root = span("root", null, "Graph Run", "INTERNAL", 0, 100, "{}");
        var child = span("bad", "root", "L1:bad", "INTERNAL", 0, -10, "{}");
        child.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        var detail = durationDetail(List.of(root, child));
        assertThat(detail.getTotalDurationMs()).isEqualTo(100L);
        assertThat(detail.getDurationReason()).isEqualTo("ROOT_DURATION");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"missing-system", "missing-graph", "foreign-body", "corrupt-body"})
    void archivedDefinitionNeverUsesGlobalHashOrUnboundOrCorruptBody(String scenario) throws Exception {
        var spans = mock(SpanRepository.class);
        var turns = mock(SessionTurnRepository.class);
        var topologies = mock(com.observability.ingest.GraphTopologyRepository.class);
        String body = "{\"graphId\":\"g1\",\"system\":\"foreign-body\",\"nodes\":[{\"id\":\"a\"}],\"edges\":[]}";
        String hash = com.observability.ingest.CanonicalJson.sha256Hex(body);
        var attrs = new java.util.HashMap<String, String>();
        attrs.put("graph.definition", com.observability.ingest.GraphDefinitionArchive.PREFIX + hash);
        if (!scenario.equals("missing-graph")) attrs.put("graph.id", "g1");
        var run = span("run", null, "Graph Run", "INTERNAL", 0, 10, new ObjectMapper().writeValueAsString(attrs));
        run.setSystemKey(scenario.equals("missing-system") ? null : "dify");
        when(spans.findByTraceIdOrderByStartTimeAsc("unbound")).thenReturn(List.of(run));
        when(turns.findByTraceId("unbound")).thenReturn(List.of());
        var row = new com.observability.ingest.GraphTopology();
        row.setDefinitionJson(scenario.equals("corrupt-body") ? body + " " : body);
        when(topologies.findBySystemKeyAndGraphIdAndContentHash("dify", "g1", hash))
                .thenReturn(java.util.Optional.of(row));
        TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "graphTopologies", topologies);
        var detail=service.getTraceDetail("unbound");
        assertThat(detail.getGraphDefinition()).isNull();
        assertThat(detail.getFieldEvidence().get("graphDefinition")).isNotEqualTo(java.util.Map.of("status","AVAILABLE"));
        org.mockito.Mockito.verify(topologies, org.mockito.Mockito.never()).findFirstByContentHash(hash);
    }

    @Test
    void archivedDefinitionIsReadByExactSystemGraphAndHashIntoDetailAndCollectedAttributes() throws Exception {
        SpanRepository spans = mock(SpanRepository.class);
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        var topologies = mock(com.observability.ingest.GraphTopologyRepository.class);
        String definition = "{\"graphId\":\"g1\",\"nodes\":[{\"id\":\"a\",\"label\":\"" + "x".repeat(8300)
                + "\"}],\"edges\":[]}";
        String hash = com.observability.ingest.CanonicalJson.sha256Hex(definition);
        String reference = com.observability.ingest.GraphDefinitionArchive.PREFIX + hash;
        SpanEntity run = span("run", null, "Graph Run", "INTERNAL", 0, 100,
                new ObjectMapper().writeValueAsString(java.util.Map.of("graph.id", "g1", "graph.definition", reference)));
        run.setSystemKey("dify");
        when(spans.findByTraceIdOrderByStartTimeAsc("archived-trace")).thenReturn(List.of(run));
        when(turns.findByTraceId("archived-trace")).thenReturn(List.of());
        var topology = new com.observability.ingest.GraphTopology();
        topology.setDefinitionJson(definition);
        when(topologies.findBySystemKeyAndGraphIdAndContentHash("dify", "g1", hash))
                .thenReturn(java.util.Optional.of(topology));
        TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "graphTopologies", topologies);
        TraceDetailVO detail = service.getTraceDetail("archived-trace");
        assertThat(detail.getGraphDefinition()).isEqualTo(definition);
        assertThat(detail.getFieldEvidence().get("graphDefinition"))
                .as("the resolved authorized archive is available, not DEFINITION_NOT_PUBLISHED")
                .isEqualTo(java.util.Map.of("status", "AVAILABLE"));
        assertThat(detail.getCollectedSpans().get(0).getAttributes()).containsEntry("graph.definition", definition)
                .containsEntry("graph.definition.ref", reference);
        org.mockito.Mockito.verify(topologies, org.mockito.Mockito.never()).findFirstByContentHash(hash);
    }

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
        assertThat(result.getCollectedSpans()).extracting(SpanNodeVO::getSpanId)
                .containsExactly("root", "run", "node", "llm");
        SpanNodeVO llm = result.getCollectedSpans().get(3);
        assertThat(llm.getParentSpanId()).isEqualTo("node");
        assertThat(llm.getOperationName()).isEqualTo("L0:qwen3-8b");
        assertThat(llm.getSpanKind()).isEqualTo("GEN_AI");
        assertThat(llm.getStatusCode()).isEqualTo("OK");
        assertThat(llm.getDurationMs()).isEqualTo(480L);
        assertThat(llm.getAttributes()).isNotNull();
        assertThat(llm.getChildren()).isEmpty();
        assertThat(llm).isNotInstanceOf(com.observability.model.SpanEntity.class);
    }

    @Test
    void selfParentCycleStillReturnsDetailAndCollectedSpans() {
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc("trace-cycle"))
                .thenReturn(List.of(
                        span("loop", "loop", "POST /cycle", "SERVER", 0, 10, "{}")));
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        when(turns.findByTraceId("trace-cycle")).thenReturn(List.of());
        TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper());

        TraceDetailVO result = service.getTraceDetail("trace-cycle");

        assertThat(result.getSpanTree()).extracting(SpanNodeVO::getSpanId).containsExactly("loop");
        assertThat(result.getSpanTree().get(0).getChildren()).isEmpty();
        assertThat(result.getCollectedSpans()).extracting(SpanNodeVO::getParentSpanId).containsExactly("loop");
    }

    @Test
    void invalidGraphDefinitionIsSkippedForTheNextInlineSnapshot() {
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc("trace-def"))
                .thenReturn(List.of(
                        span("bad", null, "Graph Run", "INTERNAL", 0, 5,
                                "{\"graph.definition\":\"{not-json\"}"),
                        span("good", "bad", "Graph Run 2", "INTERNAL", 6, 5,
                                "{\"graph.id\":\"g1\",\"graph.definition\":\"{\\\"graphId\\\":\\\"g1\\\",\\\"nodes\\\":[{\\\"id\\\":\\\"a\\\"}],\\\"edges\\\":[]}\"}")));
        SessionTurnRepository turns = mock(SessionTurnRepository.class);
        when(turns.findByTraceId("trace-def")).thenReturn(List.of());
        TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class), turns,
                mock(RedisMetricsService.class), new ObjectMapper());

        assertThat(service.getTraceDetail("trace-def").getGraphDefinition()).contains("\"graphId\":\"g1\"");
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
