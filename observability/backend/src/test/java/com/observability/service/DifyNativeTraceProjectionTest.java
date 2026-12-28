package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.ingest.CanonicalJson;
import com.observability.ingest.DifyNativeAdmission;
import com.observability.ingest.DifySourceDomain;
import com.observability.ingest.GraphRunBinding;
import com.observability.ingest.GraphRunBindingRepository;
import com.observability.ingest.GraphRunExecution;
import com.observability.ingest.GraphRunExecutionRepository;
import com.observability.ingest.GraphTopology;
import com.observability.ingest.GraphTopologyRepository;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DifyNativeTraceProjectionTest {
    private static final String TRACE = "00000000000000000000000000000001";
    private static final String SYSTEM = "dify-test";
    private static final String REGISTRATION = "registration";
    private static final String GRAPH = "sample-flow";
    private static final String RUN = "sample-run";
    private static final DifySourceDomain DOMAIN = new DifySourceDomain("tenant", "app", "release");
    private static final SystemQueryScope SCOPE = new SystemQueryScope(SYSTEM, Set.of(SYSTEM));

    private final SpanRepository spans = mock(SpanRepository.class);
    private final GraphRunBindingRepository bindings = mock(GraphRunBindingRepository.class);
    private final GraphRunExecutionRepository executions = mock(GraphRunExecutionRepository.class);
    private final GraphTopologyRepository topologies = mock(GraphTopologyRepository.class);
    private final DifyNativeAdmission admission = mock(DifyNativeAdmission.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final TraceQueryService query = new TraceQueryService(spans, mock(SessionRepository.class),
            mock(SessionTurnRepository.class), mock(RedisMetricsService.class), mapper);
    private final GraphTopology topology = new GraphTopology();
    private String modelFields = """
            "gen_ai.request.model":"fixture","gen_ai.usage.input_tokens":3,"gen_ai.usage.output_tokens":4
            """;

    @BeforeEach
    void nativeSourceAndExactPublishedRun() throws Exception {
        ReflectionTestUtils.setField(query, "difyNativeRuns", new DifyNativeRunResolver(admission, bindings, executions, mapper));
        ReflectionTestUtils.setField(query, "graphTopologies", topologies);
        when(admission.current(SYSTEM, REGISTRATION)).thenReturn(true);
        when(admission.allowsDomain(DOMAIN)).thenReturn(true);
        when(admission.usesStructuralRoot()).thenReturn(true);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenAnswer(ignored -> new ArrayList<>(nativeSpans()));
        when(spans.findByTraceIdIn(List.of(TRACE))).thenAnswer(ignored -> new ArrayList<>(nativeSpans()));

        String definition = """
                {"graphId":"sample-flow","nodes":[{"id":"node-one"}],"edges":[]}
                """;
        String hash = CanonicalJson.sha256Hex(CanonicalJson.canonicalize(mapper.readTree(definition)));
        var binding = new GraphRunBinding();
        binding.setSystemKey(SYSTEM);
        binding.setGraphId(GRAPH);
        binding.setRunId(RUN);
        binding.setContentHash(hash);
        binding.setRevision(2);
        binding.setDifyWorkflowVersion("version");
        binding.bindSourceDomain(DOMAIN);
        binding.setFinishedAt(Instant.ofEpochMilli(2380));
        binding.setSourceStatus("partial-succeeded");

        var execution = new GraphRunExecution();
        execution.setSystemKey(SYSTEM);
        execution.setRunId(RUN);
        execution.setExecutionId("execution");
        execution.setNodeId("node-one");
        when(bindings.candidates(SYSTEM, DOMAIN.tenant(), DOMAIN.app(), DOMAIN.release(),
                "execution", PageRequest.of(0, 257))).thenReturn(List.of(binding));
        when(executions.findBySystemKeyAndRunIdOrderByStepIndexAsc(SYSTEM, RUN)).thenReturn(List.of(execution));

        topology.setSystemKey(SYSTEM);
        topology.setGraphId(GRAPH);
        topology.setContentHash(hash);
        topology.setRevision(2);
        topology.setDifyWorkflowVersion("version");
        topology.setTopologySource("workflow_snapshot");
        topology.setDefinitionJson(definition);
        when(topologies.findBySystemKeyAndGraphIdAndContentHash(SYSTEM, GRAPH, hash)).thenReturn(Optional.of(topology));
    }

    @Test
    void historicalOutOfOrderFlagOnlyRecoversTheExactAsyncPair() {
        var records = new ArrayList<>(nativeSpans());
        records.get(0).setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");
        records.get(1).setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE)).thenReturn(records);
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().getDurationMs()).isEqualTo(1380L);
        records.get(2).setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().getDurationReason()).isEqualTo("CLOCK_SKEW");
        records.get(2).setClockSkewReason(null);
        records.get(1).setStartTime(records.get(0).getStartTime().minusMillis(100));
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().getDurationReason()).isEqualTo("CLOCK_SKEW");
        records.get(1).setDifyNativeRegistration(null);
        assertThat(DifyAsyncTiming.isDelivery(records.get(1), records.get(0))).isFalse();
    }

    @Test
    void shortPublisherKeepsTechnicalSpanAndFullWorkflowTimeline() {
        TraceDetailVO detail = query.findTraceDetailForRead(TRACE, SCOPE).detail();
        TraceListVO list = exactList().get(0);
        assertThat(detail.isDifyWorkflow()).isTrue();
        assertThat(list.isDifyWorkflow()).isTrue();
        assertThat(detail.getWorkflowName()).isEqualTo(GRAPH);
        assertThat(list.getWorkflowName()).isEqualTo(GRAPH);
        assertThat(detail.getWorkflowStatus()).isEqualTo("partial-succeeded");
        assertThat(list.getWorkflowStatus()).isEqualTo("partial-succeeded");
        assertThat(detail.getStatusCode()).isEqualTo("ERROR");
        assertThat(list.getStatusCode()).isEqualTo("ERROR");
        assertThat(detail.getDurationMs()).isEqualTo(1380L);
        assertThat(detail.getTotalDurationMs()).isEqualTo(1380L);
        assertThat(list.getDurationMs()).isEqualTo(1380L);
        assertThat(detail.getDurationReason()).isEqualTo("DIFY_TRACE_ENVELOPE");
        assertThat(list.getDurationReason()).isEqualTo(detail.getDurationReason());
        assertThat(detail.getTraceStartEpochMs()).isEqualTo(1700000000000L);
        assertThat(detail.getSessionId()).isEqualTo("session-one");
        assertThat(list.getSessionId()).isEqualTo("session-one");
        assertThat(detail.getUserId()).isEqualTo("actor-one");
        assertThat(list.getUserId()).isEqualTo("actor-one");
        assertThat(list.getTokenTotal()).isEqualTo(7L);
        assertThat(detail.getTokenTotal()).isEqualTo(7L);
        assertThat(detail.getTtftMs()).isNull();

        SpanNodeVO publisher = detail.getSpanTree().get(0);
        assertThat(publisher.getOperationName()).isEqualTo("Dify task publish");
        assertThat(publisher.getDurationMs()).isEqualTo(3L);
        assertThat(publisher.getSpanKind()).isEqualTo("OTHER");
        SpanNodeVO workflow = publisher.getChildren().get(0).getChildren().get(0);
        assertThat(workflow.getSpanKind()).isEqualTo("GRAPH_RUN");
        assertThat(workflow.getOperationName()).isEqualTo("Dify Workflow");
        assertThat(workflow.getSpanId()).isEqualTo(detail.getBusinessRuns().get(0).definitionRef().spanId());
        SpanNodeVO node = workflow.getChildren().get(0);
        assertThat(node.getSpanKind()).isEqualTo("GRAPH_NODE");
        assertThat(node.getStatusCode()).isEqualTo("ERROR");
        assertThat(node.getOperationName()).isEqualTo("Dify Node (llm)");
        assertThat(node.getNodeId()).isEqualTo("node-one");
        assertThat(node.getAttributes()).containsEntry("node.execution_id", "execution");
        assertThat(detail.getCollectedSpans()).hasSize(5);
        assertThat(detail.getWaterfallSpans()).hasSize(2);
        List<Long> starts = detail.getWaterfallSpans().stream()
                .map(row -> (Long) ((Map<?, ?>) row).get("startOffsetMs")).toList();
        assertThat(starts).containsExactly(10L, 20L);
    }

    @Test
    void explicitEpochTtftAndTotalOnlyUsageUseExactModelExecution() {
        modelFields = """
                "gen_ai.usage.total_tokens":11,"llm.first_token_time":1700000000088
                """;
        TraceDetailVO detail = query.findTraceDetailForRead(TRACE, SCOPE).detail();
        TraceListVO list = exactList().get(0);
        assertThat(list.getTokenTotal()).isEqualTo(11L);
        assertThat(detail.getTokenTotal()).isEqualTo(11L);
        assertThat(list.getTtftMs()).isEqualTo(88L);
        assertThat(detail.getTtftMs()).isEqualTo(88L);
        assertThat(detail.getFieldEvidence().get("ttft")).isEqualTo(Map.of(
                "status", "AVAILABLE", "source", "DIFY_EXPLICIT_TTFT"));
    }

    @Test
    void outOfEnvelopeTtftDoesNotFallBackToModelSpanTiming() {
        modelFields = """
                "gen_ai.usage.total_tokens":11,"llm.first_token_time":1381
                """;
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().getTtftMs()).isNull();
        assertThat(exactList().get(0).getTtftMs()).isNull();
    }

    @Test
    void workflowUsageWithoutNodeUsageIsNotCounted() {
        modelFields = """
                "gen_ai.request.model":"fixture"
                """;
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().getTokenTotal()).isNull();
        assertThat(exactList().get(0).getTokenTotal()).isNull();
    }

    @Test
    void versionMismatchKeepsTechnicalDetailAndExcludesListEvenWithModelAttributes() {
        topology.setDifyWorkflowVersion("wrong-version");
        TraceDetailVO detail = query.findTraceDetailForRead(TRACE, SCOPE).detail();
        assertThat(detail.isDifyWorkflow()).isFalse();
        assertThat(detail.getWorkflowName()).isNull();
        assertThat(detail.getWorkflowStatus()).isNull();
        assertThat(detail.getGraphDefinition()).isNull();
        assertThat(detail.getCollectedSpans()).extracting(SpanNodeVO::getSpanKind).containsOnly("OTHER");
        assertThat(exactList()).isEmpty();
    }

    @Test
    void revokedRegistrationCannotPublishBusinessRunOrWorkflowSummary() {
        when(admission.current(SYSTEM, REGISTRATION)).thenReturn(false);
        TraceDetailVO detail = query.findTraceDetailForRead(TRACE, SCOPE).detail();
        assertThat(detail.isDifyWorkflow()).isFalse();
        assertThat(detail.getBusinessRuns()).isNullOrEmpty();
        assertThat(exactList()).isEmpty();
    }

    @Test
    void sourceDomainWithoutExactManifestGraphAndVersionCannotBindTrace() {
        var policy = mock(DifyNativeAdmission.ManifestAccess.class);
        when(admission.manifestManaged(SYSTEM)).thenReturn(true);
        when(admission.manifestAccess(SYSTEM)).thenReturn(policy);
        when(policy.allowsDomain(DOMAIN)).thenReturn(true);

        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().isDifyWorkflow()).isFalse();
        assertThat(exactList()).isEmpty();

        when(policy.allowsPublication(DOMAIN, "version", GRAPH, false)).thenReturn(true);
        assertThat(query.findTraceDetailForRead(TRACE, SCOPE).detail().isDifyWorkflow()).isTrue();
        assertThat(exactList()).hasSize(1);
    }

    @SuppressWarnings("unchecked")
    private List<TraceListVO> exactList() {
        return (List<TraceListVO>) query.listTracesPaginated(null, null, null, null, null, TRACE,
                null, 10, 0, 10, SCOPE).get("content");
    }

    private List<SpanEntity> nativeSpans() {
        return List.of(
                span(1, 0, "PRODUCER", "", 1000, 3, "OK", "{}"),
                span(2, 1, "CONSUMER", "", 1005, 1375, "OK", "{}"),
                span(3, 2, "INTERNAL", "", 1010, 1370, "OK", """
                        {"dify.tenant_id":"tenant","dify.app_id":"app","dify.workflow_id":"release",
                         "session.id":"session-one","user.id":"actor-one","gen_ai.usage.total_tokens":999}
                        """),
                span(4, 3, "INTERNAL", "", 1020, 1360, "ERROR", """
                        {"node.type":"llm","node.id":"node-one","node.execution_id":"execution",
                         %s}
                        """.formatted(modelFields)),
                span(5, 4, "CLIENT", "Dify SQL SELECT", 1040, 6, "OK", "{}"));
    }

    private SpanEntity span(int id, int parent, String kind, String name, long start, long duration,
                            String status, String attributes) {
        SpanEntity span = new SpanEntity();
        span.setTraceId(TRACE);
        span.setSpanId(String.format("%016x", id));
        span.setParentSpanId(parent == 0 ? null : String.format("%016x", parent));
        span.setSystemKey(SYSTEM);
        span.setDifyNativeRegistration(REGISTRATION);
        span.setServiceName("dify");
        span.setKind(kind);
        span.setOperationName(name);
        span.setStartTime(Instant.ofEpochMilli(1700000000000L + start - 1000));
        span.setEndTime(Instant.ofEpochMilli(1700000000000L + start - 1000 + duration));
        span.setDurationMs(duration);
        span.setStatusCode(status);
        span.setAttributes(attributes);
        return span;
    }
}
