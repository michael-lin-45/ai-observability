package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.controller.AuxModelController;
import com.observability.dto.ApiResponse;
import com.observability.dto.AuxModelCallVO;
import com.observability.dto.AuxModelSummaryVO;
import com.observability.dto.AuxModelSummaryVO.GroupSummary;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.insight.InsightWindow;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.SystemQueryScope;
import com.observability.security.ScopeRequestException;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import com.observability.security.SystemScopeService;
import com.observability.service.AuxModelSummaryService;
import com.observability.service.RedisMetricsService;
import com.observability.service.TraceQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Package A contract tests covering Spec 72 §2 and test matrix A01, A03, A04, A07, A08:
 * - Strict auxiliary model classification split before generic GEN_AI inference
 * - Zero pollution of existing generation LLM counts, token totals, token breakdown, and TTFT
 * - Deduplication of replayed span exports by (systemKey, traceId, spanId)
 * - Strict usage validation (no double count, no negative/mismatch acceptance, no zero-coercion)
 * - Privacy filtering of auxiliary model projections
 * - Raw-sample percentile recomputation and gap reporting
 * - Scoped HTTP controller contract for GET /api/v1/ai/model-calls/summary
 */
class CardAuxModelContractTest {

    private static final String SYS = "alpha-app";
    private static final String TRACE = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final Instant T0 = Instant.parse("2026-12-25T10:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private TraceQueryService traceService(SpanRepository spanRepo) {
        return new TraceQueryService(
                spanRepo,
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                mapper
        );
    }

    private TraceDetailVO detailOf(List<SpanEntity> spans) throws Exception {
        SpanRepository repo = mock(SpanRepository.class);
        TraceQueryService svc = traceService(repo);
        Method m = TraceQueryService.class.getDeclaredMethod("assembleTraceDetail", String.class, List.class);
        m.setAccessible(true);
        return (TraceDetailVO) m.invoke(svc, TRACE, spans);
    }

    private TraceListVO listVoOf(List<SpanEntity> spans) throws Exception {
        SpanRepository repo = mock(SpanRepository.class);
        TraceQueryService svc = traceService(repo);
        Method m = TraceQueryService.class.getDeclaredMethod("buildTraceListVOFromSpans", List.class);
        m.setAccessible(true);
        return (TraceListVO) m.invoke(svc, spans);
    }

    private String json(Map<String, Object> map) {
        try {
            return mapper.writeValueAsString(map);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private SpanEntity span(String systemKey, String traceId, String spanId, String parentSpanId,
                            String op, String kind, long offsetMs, long durMs, String status,
                            Map<String, Object> attrs) {
        SpanEntity s = new SpanEntity();
        s.setSystemKey(systemKey);
        s.setTraceId(traceId);
        s.setSpanId(spanId);
        s.setParentSpanId(parentSpanId);
        s.setServiceName("svc-gateway");
        s.setOperationName(op);
        s.setKind(kind);
        s.setStartTime(T0.plusMillis(offsetMs));
        s.setEndTime(T0.plusMillis(offsetMs + durMs));
        s.setDurationMs(durMs);
        s.setStatusCode(status);
        s.setAttributes(attrs == null ? "{}" : json(attrs));
        return s;
    }

    private SpanNodeVO findNode(List<SpanNodeVO> nodes, String spanId) {
        if (nodes == null) return null;
        for (SpanNodeVO n : nodes) {
            if (spanId.equals(n.getSpanId())) return n;
            SpanNodeVO hit = findNode(n.getChildren(), spanId);
            if (hit != null) return hit;
        }
        return null;
    }

    // ==================== A01 ====================

    @Test
    @SuppressWarnings("unchecked")
    void a01_mixedGenEmbeddingAndUnreportedRecStayStrictlySeparatedWithNoHybridTotal() throws Exception {
        SpanEntity root = span(SYS, TRACE, "s-root", null, "POST /api/chat", "SERVER", 0, 1200, "OK", Map.of());
        SpanEntity node = span(SYS, TRACE, "s-node", "s-root", "agent.graph.node search", "INTERNAL", 50, 900, "OK",
                Map.of("ai.span.kind", "GRAPH_NODE", "graph.node.id", "search", "graph.run.id", "run-1"));
        SpanEntity gen = span(SYS, TRACE, "s-gen", "s-node", "llm:gen-model", "CLIENT", 100, 400, "OK",
                Map.of("gen_ai.request.model", "gen-v1", "ai.token.input", "800", "ai.token.output", "120"));
        SpanEntity emb = span(SYS, TRACE, "s-emb", "s-node", "aux:embedBatch", "INTERNAL", 520, 180, "OK",
                Map.ofEntries(
                        Map.entry("ai.aux.kind", "EMBEDDING"),
                        Map.entry("ai.aux.operation", "embedBatch"),
                        Map.entry("ai.aux.model", "emb-v1"),
                        Map.entry("ai.aux.version", "1.0"),
                        Map.entry("ai.aux.outcome", "SUCCESS"),
                        Map.entry("ai.aux.attempt_count", "1"),
                        Map.entry("ai.aux.item_count", "4"),
                        Map.entry("ai.aux.usage_state", "MEASURED"),
                        Map.entry("ai.aux.input_tokens", "36"),
                        Map.entry("ai.aux.unit", "tokens"),
                        // Deliberately attach gen_ai.* fields to prove aux split executes BEFORE generic GEN_AI inference.
                        Map.entry("gen_ai.request.model", "emb-v1"),
                        Map.entry("ai.token.input", "36")
                ));
        SpanEntity embHttp = span(SYS, TRACE, "s-emb-http", "s-emb", "HTTP POST", "CLIENT", 525, 170, "OK",
                Map.of("http.request.method", "POST", "http.response.status_code", "200"));
        SpanEntity rec = span(SYS, TRACE, "s-rec", "s-node", "aux:recommend", "INTERNAL", 710, 220, "OK",
                Map.of(
                        "ai.aux.kind", "recommendation",
                        "ai.aux.operation", "recommend",
                        "ai.aux.model", "rec-v1",
                        "ai.aux.version", "2.1",
                        "ai.aux.outcome", "SUCCESS",
                        "ai.aux.attempt_count", "1",
                        "ai.aux.candidate_count", "20",
                        "ai.aux.result_count", "3",
                        "ai.aux.usage_state", "UNREPORTED",
                        "max_completion_tokens", "3"
                ));

        List<SpanEntity> spans = List.of(root, node, gen, emb, embHttp, rec);
        TraceListVO listVo = listVoOf(spans);
        TraceDetailVO detailVo = detailOf(spans);

        // Generation accounting is completely untouched by auxiliary calls.
        assertThat(listVo.getLlmCalls()).isEqualTo(1);
        assertThat(listVo.getTokenTotal()).isEqualTo(920L);

        // Waterfall includes GEN_AI, EMBEDDING, RECOMMENDATION and keeps parent-child HTTP link.
        List<String> wfKinds = detailVo.getWaterfallSpans().stream()
                .map(w -> (String) ((Map<String, Object>) w).get("spanKind"))
                .toList();
        assertThat(wfKinds).contains("GRAPH_NODE", "GEN_AI", "EMBEDDING", "RECOMMENDATION");

        SpanNodeVO embNode = findNode(detailVo.getSpanTree(), "s-emb");
        assertThat(embNode.getSpanKind()).isEqualTo("EMBEDDING");
        assertThat(embNode.getTokenBreakdown()).isNull();
        assertThat(embNode.getChildren()).extracting(SpanNodeVO::getSpanId).containsExactly("s-emb-http");

        SpanNodeVO recNode = findNode(detailVo.getSpanTree(), "s-rec");
        assertThat(recNode.getSpanKind()).isEqualTo("RECOMMENDATION");

        // Auxiliary call list contains strictly the 2 aux calls with node linkage.
        assertThat(detailVo.getAuxModelCalls()).hasSize(2);
        AuxModelCallVO embCall = detailVo.getAuxModelCalls().stream()
                .filter(c -> "EMBEDDING".equals(c.kind())).findFirst().orElseThrow();
        assertThat(embCall.itemCount()).isEqualTo(4);
        assertThat(embCall.inputTokens()).isEqualTo(36L);
        assertThat(embCall.outputTokens()).isNull();
        assertThat(embCall.totalTokens()).isNull();
        assertThat(embCall.usageState()).isEqualTo("MEASURED");
        assertThat(embCall.nodeSpanId()).isEqualTo("s-node");

        AuxModelCallVO recCall = detailVo.getAuxModelCalls().stream()
                .filter(c -> "RECOMMENDATION".equals(c.kind())).findFirst().orElseThrow();
        assertThat(recCall.usageState()).isEqualTo("UNREPORTED");
        assertThat(recCall.inputTokens()).isNull();
        assertThat(recCall.outputTokens()).isNull();
        assertThat(recCall.totalTokens()).isNull();
        assertThat(recCall.candidateCount()).isEqualTo(20);
        assertThat(recCall.resultCount()).isEqualTo(3);

        // Summary: 3 logical calls, Gen=920, Emb=36 in, Rec=UNREPORTED, coverage=2/3, NO hybrid total.
        AuxModelSummaryVO summary = detailVo.getAuxModelSummary();
        assertThat(summary).isNotNull();
        assertThat(summary.dataScope()).isEqualTo("COLLECTED_CALLS");
        assertThat(summary.all().logicalCalls()).isEqualTo(3);
        assertThat(summary.all().usageCoverage().label()).isEqualTo("2/3");
        assertThat(summary.all().usageCoverage().reportedCount()).isEqualTo(2);
        assertThat(summary.all().usageCoverage().totalCalls()).isEqualTo(3);
        assertThat(summary.all().usageCoverage().unreportedCount()).isEqualTo(1);
        assertThat(summary.all().hybridTokenTotal()).isNull();

        GroupSummary genGroup = summary.groups().get("GENERATION");
        assertThat(genGroup.logicalCalls()).isEqualTo(1);
        assertThat(genGroup.totalTokens()).isEqualTo(920L);
        assertThat(genGroup.totalTokensStatus()).isEqualTo("COMPLETE");

        GroupSummary embGroup = summary.groups().get("EMBEDDING");
        assertThat(embGroup.logicalCalls()).isEqualTo(1);
        assertThat(embGroup.inputTokens()).isEqualTo(36L);
        assertThat(embGroup.outputTokens()).isNull();
        assertThat(embGroup.totalTokens()).isNull();
        assertThat(embGroup.totalTokensStatus()).isEqualTo("INPUT_ONLY");

        GroupSummary recGroup = summary.groups().get("RECOMMENDATION");
        assertThat(recGroup.logicalCalls()).isEqualTo(1);
        assertThat(recGroup.totalTokens()).isNull();
        assertThat(recGroup.totalTokensStatus()).isEqualTo("UNREPORTED");
    }

    // ==================== A03 ====================

    @Test
    void a03_retryAndReplayedSpanExportYieldExactLogicalPhysicalAndRetryCounts() throws Exception {
        SpanEntity root = span(SYS, TRACE, "r0", null, "POST /api/chat", "SERVER", 0, 1000, "OK", Map.of());
        SpanEntity aux1 = span(SYS, TRACE, "aux-1", "r0", "aux:recommend", "INTERNAL", 50, 400, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.attempt_count", "2", "ai.aux.outcome", "SUCCESS"));
        SpanEntity http1Fail = span(SYS, TRACE, "http-1a", "aux-1", "HTTP POST", "CLIENT", 55, 200, "ERROR",
                Map.of("http.request.method", "POST", "http.response.status_code", "504"));
        SpanEntity http1Ok = span(SYS, TRACE, "http-1b", "aux-1", "HTTP POST", "CLIENT", 260, 180, "OK",
                Map.of("http.request.method", "POST", "http.response.status_code", "200"));
        // Exact replay exports of aux-1 and http-1a.
        SpanEntity aux1Replay = span(SYS, TRACE, "aux-1", "r0", "aux:recommend", "INTERNAL", 50, 400, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.attempt_count", "2", "ai.aux.outcome", "SUCCESS"));
        SpanEntity http1FailReplay = span(SYS, TRACE, "http-1a", "aux-1", "HTTP POST", "CLIENT", 55, 200, "ERROR",
                Map.of("http.request.method", "POST", "http.response.status_code", "504"));
        // Second proactive logical call.
        SpanEntity aux2 = span(SYS, TRACE, "aux-2", "r0", "aux:recommend", "INTERNAL", 500, 150, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.attempt_count", "1", "ai.aux.outcome", "SUCCESS"));
        SpanEntity http2Ok = span(SYS, TRACE, "http-2a", "aux-2", "HTTP POST", "CLIENT", 505, 140, "OK",
                Map.of("http.request.method", "POST", "http.response.status_code", "200"));

        TraceDetailVO detailVo = detailOf(List.of(root, aux1, http1Fail, http1Ok, aux1Replay, http1FailReplay, aux2, http2Ok));
        AuxModelSummaryVO summary = detailVo.getAuxModelSummary();

        assertThat(summary.deduplicatedReplayCount()).isEqualTo(2);
        assertThat(detailVo.getAuxModelCalls()).hasSize(2);

        GroupSummary recGroup = summary.groups().get("RECOMMENDATION");
        assertThat(recGroup.logicalCalls()).isEqualTo(2);
        assertThat(recGroup.physicalAttempts()).isEqualTo(3);
        assertThat(recGroup.retryCount()).isEqualTo(1);
        assertThat(recGroup.failedCalls()).isEqualTo(0);

        AuxModelCallVO firstCall = detailVo.getAuxModelCalls().stream()
                .filter(c -> "aux-1".equals(c.spanId())).findFirst().orElseThrow();
        assertThat(firstCall.attemptCount()).isEqualTo(2);
        assertThat(firstCall.retryCount()).isEqualTo(1);
        assertThat(firstCall.childHttpAttemptCount()).isEqualTo(2);
        assertThat(firstCall.failedHttpAttemptCount()).isEqualTo(1);

        // First failed HTTP child span is preserved on the detail tree.
        SpanNodeVO failedChild = findNode(detailVo.getSpanTree(), "http-1a");
        assertThat(failedChild).isNotNull();
        assertThat(failedChild.getStatusCode()).isEqualTo("ERROR");

        // Distinct systemKey or traceId must NOT collide during deduplication.
        SpanEntity otherSysSameSpanId = span("beta-app", TRACE, "aux-1", "r0", "aux:recommend", "INTERNAL", 50, 100, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION"));
        var dedup = AuxModelSummaryService.deduplicateByIdentity(List.of(aux1, aux1Replay, otherSysSameSpanId));
        assertThat(dedup.spans()).hasSize(2);
        assertThat(dedup.replayedCount()).isEqualTo(1);
    }

    // ==================== A04 ====================

    @Test
    void a04_strictUsageValidationRejectsNegativeAndConflictingAndNeverDoubleCountsOrCoercesToZero() {
        // Total-only: preserve total without guessing input/output split.
        var totalOnly = AuxModelSummaryService.parseAuxUsage("RECOMMENDATION",
                Map.of("ai.aux.total_tokens", "100", "ai.aux.unit", "tokens"));
        assertThat(totalOnly.usageState()).isEqualTo("MEASURED");
        assertThat(totalOnly.inputTokens()).isNull();
        assertThat(totalOnly.outputTokens()).isNull();
        assertThat(totalOnly.totalTokens()).isEqualTo(100L);
        assertThat(totalOnly.reason()).isEqualTo("TOTAL_ONLY");

        // Consistent input + output + total: preserved, and summary counts total ONCE (tested below).
        var consistent = AuxModelSummaryService.parseAuxUsage("RECOMMENDATION",
                Map.of("ai.aux.input_tokens", "30", "ai.aux.output_tokens", "70", "ai.aux.total_tokens", "100"));
        assertThat(consistent.usageState()).isEqualTo("MEASURED");
        assertThat(consistent.inputTokens()).isEqualTo(30L);
        assertThat(consistent.outputTokens()).isEqualTo(70L);
        assertThat(consistent.totalTokens()).isEqualTo(100L);
        assertThat(consistent.reason()).isEqualTo("CONSISTENT_ALL");

        // Negative value -> INVALID, all nulls.
        var negative = AuxModelSummaryService.parseAuxUsage("EMBEDDING",
                Map.of("ai.aux.input_tokens", "-5"));
        assertThat(negative.usageState()).isEqualTo("INVALID");
        assertThat(negative.inputTokens()).isNull();
        assertThat(negative.outputTokens()).isNull();
        assertThat(negative.totalTokens()).isNull();
        assertThat(negative.reason()).isEqualTo("NEGATIVE_VALUE");

        // Conflicting input + output != total -> INVALID, all nulls.
        var mismatch = AuxModelSummaryService.parseAuxUsage("RECOMMENDATION",
                Map.of("ai.aux.input_tokens", "30", "ai.aux.output_tokens", "70", "ai.aux.total_tokens", "120"));
        assertThat(mismatch.usageState()).isEqualTo("INVALID");
        assertThat(mismatch.inputTokens()).isNull();
        assertThat(mismatch.outputTokens()).isNull();
        assertThat(mismatch.totalTokens()).isNull();
        assertThat(mismatch.reason()).isEqualTo("TOTAL_MISMATCH");

        // Missing usage even when max_completion_tokens / vector_dim / item_count are present -> UNREPORTED (not 0!).
        var missing = AuxModelSummaryService.parseAuxUsage("EMBEDDING",
                Map.of("max_completion_tokens", "3", "vector_dim", "1024", "ai.aux.item_count", "8"));
        assertThat(missing.usageState()).isEqualTo("UNREPORTED");
        assertThat(missing.inputTokens()).isNull();
        assertThat(missing.outputTokens()).isNull();
        assertThat(missing.totalTokens()).isNull();

        // Partial input + total (valid vs invalid).
        var partialOk = AuxModelSummaryService.parseAuxUsage("RECOMMENDATION",
                Map.of("ai.aux.input_tokens", "30", "ai.aux.total_tokens", "100"));
        assertThat(partialOk.usageState()).isEqualTo("PARTIAL");
        assertThat(partialOk.inputTokens()).isEqualTo(30L);
        assertThat(partialOk.outputTokens()).isNull();
        assertThat(partialOk.totalTokens()).isEqualTo(100L);

        var partialBad = AuxModelSummaryService.parseAuxUsage("RECOMMENDATION",
                Map.of("ai.aux.input_tokens", "120", "ai.aux.total_tokens", "100"));
        assertThat(partialBad.usageState()).isEqualTo("INVALID");

        // Non-numeric usage -> INVALID.
        var nonNumeric = AuxModelSummaryService.parseAuxUsage("RERANK",
                Map.of("ai.aux.total_tokens", "12.5"));
        assertThat(nonNumeric.usageState()).isEqualTo("INVALID");

        // Summary counts consistent (30+70=100) + total-only (100) = 200 ONCE (never 300!).
        SpanEntity s1 = span(SYS, TRACE, "c1", null, "aux:rec", "INTERNAL", 0, 50, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.input_tokens", "30",
                        "ai.aux.output_tokens", "70", "ai.aux.total_tokens", "100"));
        SpanEntity s2 = span(SYS, TRACE, "c2", null, "aux:rec", "INTERNAL", 60, 50, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.total_tokens", "100"));
        SpanEntity s3 = span(SYS, TRACE, "c3", null, "aux:rec", "INTERNAL", 120, 50, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.input_tokens", "-1"));
        SpanEntity s4 = span(SYS, TRACE, "c4", null, "aux:rec", "INTERNAL", 180, 50, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.input_tokens", "10",
                        "ai.aux.output_tokens", "20", "ai.aux.total_tokens", "99"));
        SpanEntity s5 = span(SYS, TRACE, "c5", null, "aux:rec", "INTERNAL", 240, 50, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION"));

        AuxModelSummaryVO summary = new AuxModelSummaryService(mock(SpanRepository.class), mapper)
                .summarizeTrace(List.of(s1, s2, s3, s4, s5)).summary();
        GroupSummary rec = summary.groups().get("RECOMMENDATION");
        assertThat(rec.usageCoverage().measuredCount()).isEqualTo(2);
        assertThat(rec.usageCoverage().invalidCount()).isEqualTo(2);
        assertThat(rec.usageCoverage().unreportedCount()).isEqualTo(1);
        assertThat(rec.usageCoverage().label()).isEqualTo("2/5");
        assertThat(rec.totalTokens()).isNull();
        assertThat(rec.partialReportedTotalTokens()).isEqualTo(200L);
        assertThat(rec.totalTokensStatus()).isEqualTo("INCOMPLETE");
        assertThat(summary.gaps()).extracting(AuxModelSummaryVO.GapNote::code)
                .contains("INVALID_USAGE", "UNREPORTED_USAGE", "QUALITY_LABELS_MISSING");
    }

    // ==================== A07 ====================

    @Test
    void a07_auxHttp502DoesNotPolluteGenSuccessAndGenMissingUsageIsNeverFilledByAux() throws Exception {
        // Part 1: Aux HTTP 502 while Gen succeeds.
        SpanEntity root = span(SYS, TRACE, "r1", null, "POST /api/chat", "SERVER", 0, 800, "OK", Map.of());
        SpanEntity gen = span(SYS, TRACE, "g1", "r1", "llm:gen-model", "CLIENT", 20, 300, "OK",
                Map.of("gen_ai.request.model", "gen-v1", "ai.token.input", "800", "ai.token.output", "120"));
        SpanEntity auxFail = span(SYS, TRACE, "a1", "r1", "aux:rerank", "INTERNAL", 350, 200, "ERROR",
                Map.of("ai.aux.kind", "RERANK", "ai.aux.outcome", "ERROR", "ai.aux.attempt_count", "1"));
        SpanEntity http502 = span(SYS, TRACE, "h502", "a1", "HTTP POST", "CLIENT", 355, 190, "ERROR",
                Map.of("http.request.method", "POST", "http.response.status_code", "502"));

        TraceListVO listVo = listVoOf(List.of(root, gen, auxFail, http502));
        TraceDetailVO detailVo = detailOf(List.of(root, gen, auxFail, http502));

        assertThat(listVo.getLlmCalls()).isEqualTo(1);
        assertThat(listVo.getTokenTotal()).isEqualTo(920L);
        assertThat(detailVo.getAuxModelSummary().groups().get("GENERATION").failedCalls()).isEqualTo(0);
        assertThat(detailVo.getAuxModelSummary().groups().get("GENERATION").totalTokens()).isEqualTo(920L);
        assertThat(detailVo.getAuxModelSummary().groups().get("RERANK").failedCalls()).isEqualTo(1);
        assertThat(detailVo.getAuxModelSummary().groups().get("RERANK").failureRate()).isEqualTo(1.0);
        assertThat(detailVo.getAuxModelCalls().get(0).errorCode()).isEqualTo("502");
        assertThat(findNode(detailVo.getSpanTree(), "h502")).isNotNull();

        // Part 2: Gen missing usage while fallback aux returns items (even with aux tokens!).
        SpanEntity genMissing = span(SYS, TRACE, "g-miss", "r1", "llm:gen-model", "CLIENT", 20, 300, "OK",
                Map.of("gen_ai.request.model", "gen-v1"));
        SpanEntity auxFallback = span(SYS, TRACE, "a-fb", "r1", "aux:recommend", "INTERNAL", 350, 120, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.result_count", "3",
                        "ai.aux.usage_state", "MEASURED", "ai.aux.input_tokens", "50",
                        "ai.aux.output_tokens", "10", "ai.aux.total_tokens", "60",
                        "ai.token.input", "50", "ai.token.output", "10"));

        TraceListVO missingListVo = listVoOf(List.of(root, genMissing, auxFallback));
        TraceDetailVO missingDetailVo = detailOf(List.of(root, genMissing, auxFallback));

        // Gen total remains NULL — aux tokens MUST NOT fill it!
        assertThat(missingListVo.getLlmCalls()).isEqualTo(1);
        assertThat(missingListVo.getTokenTotal()).isNull();
        assertThat(missingDetailVo.getAuxModelSummary().groups().get("GENERATION").totalTokens()).isNull();
        assertThat(missingDetailVo.getAuxModelSummary().groups().get("GENERATION").totalTokensStatus()).isEqualTo("UNREPORTED");
        assertThat(missingDetailVo.getAuxModelSummary().groups().get("RECOMMENDATION").totalTokens()).isEqualTo(60L);
        assertThat(missingDetailVo.getAuxModelSummary().all().hybridTokenTotal()).isNull();

        // Part 3: 2 Gen calls (1 measured 120, 1 missing) -> Gen total remains INCOMPLETE (null), partial=120.
        SpanEntity genMeasured = span(SYS, TRACE, "g-ok", "r1", "llm:gen-model", "CLIENT", 10, 100, "OK",
                Map.of("ai.token.input", "100", "ai.token.output", "20"));
        TraceDetailVO partialGenDetail = detailOf(List.of(root, genMeasured, genMissing, auxFallback));
        GroupSummary genGroup = partialGenDetail.getAuxModelSummary().groups().get("GENERATION");
        assertThat(genGroup.totalTokens()).isNull();
        assertThat(genGroup.totalTokensStatus()).isEqualTo("INCOMPLETE");
        assertThat(genGroup.partialReportedTotalTokens()).isEqualTo(120L);
        assertThat(partialGenDetail.getAuxModelSummary().gaps())
                .extracting(AuxModelSummaryVO.GapNote::code)
                .contains("TOKEN_TOTAL_INCOMPLETE");
    }

    // ==================== A08 ====================

    @Test
    void a08_failureRatesAndPercentilesRecomputedFromRawSamplesWithGapsFlagged() {
        List<SpanEntity> spans = new ArrayList<>();
        // 1 Generation call, OK, 500ms.
        spans.add(span(SYS, TRACE, "g1", null, "llm:gen-model", "CLIENT", 0, 500, "OK",
                Map.of("gen_ai.request.model", "gen-v1", "ai.token.input", "100", "ai.token.output", "50")));
        // 9 Aux calls, 2 failed, latencies [10, 20, 30, 40, 50, 60, 70, 80, 90].
        long[] auxDurations = {10, 20, 30, 40, 50, 60, 70, 80, 90};
        for (int i = 0; i < auxDurations.length; i++) {
            boolean fail = (i == 2 || i == 7);
            spans.add(span(SYS, TRACE, "a" + i, null, "aux:recommend", "INTERNAL", 600 + i * 100L,
                    auxDurations[i], fail ? "ERROR" : "OK",
                    Map.of(
                            "ai.aux.kind", "RECOMMENDATION",
                            "ai.aux.outcome", fail ? "ERROR" : "SUCCESS",
                            "ai.aux.usage_state", i == 0 ? "UNREPORTED" : "MEASURED",
                            "ai.aux.total_tokens", i == 0 ? "" : "10"
                    )));
        }

        SpanRepository repo = mock(SpanRepository.class);
        when(repo.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(anyList(), any(), any()))
                .thenReturn(spans);
        AuxModelSummaryService service = new AuxModelSummaryService(repo, mapper);

        AuxModelSummaryVO summary = service.queryModelCallsSummary(
                List.of(SYS), T0.minusSeconds(60), T0.plusSeconds(3600), "ALL");

        assertThat(summary.dataScope()).isEqualTo("COLLECTED_CALLS");
        GroupSummary gen = summary.groups().get("GENERATION");
        GroupSummary rec = summary.groups().get("RECOMMENDATION");

        assertThat(gen.logicalCalls()).isEqualTo(1);
        assertThat(gen.failedCalls()).isEqualTo(0);
        assertThat(gen.failureRate()).isEqualTo(0.0);
        assertThat(gen.latencyP95Ms()).isEqualTo(500L);

        assertThat(rec.logicalCalls()).isEqualTo(9);
        assertThat(rec.failedCalls()).isEqualTo(2);
        assertThat(rec.failureRate()).isCloseTo(2.0 / 9.0, within(1e-9));
        assertThat(rec.latencyP50Ms()).isEqualTo(50L);
        assertThat(rec.latencyP95Ms()).isEqualTo(90L);

        // Overall: comparable failure rate = 2/10 = 0.2; P95 recomputed from raw [10..90, 500] = 500 (NOT avg 295!).
        assertThat(summary.all().logicalCalls()).isEqualTo(10);
        assertThat(summary.all().failedCalls()).isEqualTo(2);
        assertThat(summary.all().failureRateComparable()).isTrue();
        assertThat(summary.all().failureRate()).isCloseTo(0.2, within(1e-9));
        assertThat(summary.all().latencySamples()).isEqualTo(10);
        assertThat(summary.all().latencyP50Ms()).isEqualTo(50L);
        assertThat(summary.all().latencyP95Ms()).isEqualTo(500L);
        assertThat(summary.all().latencyP95Ms()).isNotEqualTo((500L + 90L) / 2L);
        assertThat(summary.all().hybridTokenTotal()).isNull();

        assertThat(summary.gaps()).extracting(AuxModelSummaryVO.GapNote::code)
                .contains("UNREPORTED_USAGE", "QUALITY_LABELS_MISSING");

        // DEGRADED_EMPTY is tracked separately from technical failure rate.
        SpanEntity degradedEmpty = span(SYS, TRACE, "de1", null, "aux:recommend", "INTERNAL", 0, 40, "OK",
                Map.of("ai.aux.kind", "RECOMMENDATION", "ai.aux.outcome", "DEGRADED_EMPTY"));
        GroupSummary deGroup = service.summarizeTrace(List.of(degradedEmpty)).summary().groups().get("RECOMMENDATION");
        assertThat(deGroup.failedCalls()).isEqualTo(0);
        assertThat(deGroup.degradedEmptyCount()).isEqualTo(1);
    }

    // ==================== Privacy, Legacy Compat, InsightActivity & Controller ====================

    @Test
    void auxSpanPrivacyFiltersSensitiveFieldsAndPreservesLegacySpanClassification() throws Exception {
        SpanEntity auxWithSecrets = span(SYS, TRACE, "priv-aux", null, "aux:recommend", "INTERNAL", 0, 50, "OK",
                Map.ofEntries(
                        Map.entry("ai.aux.kind", "RECOMMENDATION"),
                        Map.entry("ai.aux.model", "rec-v1"),
                        Map.entry("ai.aux.usage_state", "UNREPORTED"),
                        Map.entry("ai.io.prompt", "SECRET_PROMPT"),
                        Map.entry("ai.io.response", "SECRET_RESPONSE"),
                        Map.entry("user.profile", "VIP_HIGH_BALANCE"),
                        Map.entry("location.coords", "31.23,121.47"),
                        Map.entry("candidate.ids", "c1,c2,c3"),
                        Map.entry("vector.payload", "[0.1,0.2,0.3]"),
                        Map.entry("product.text", "PRIVATE_PRODUCT_COPY"),
                        Map.entry("http.request.header.authorization", "Bearer secret-token")
                ));
        SpanEntity legacyGen = span(SYS, TRACE, "legacy-gen", null, "L2:legacy-model", "CLIENT", 60, 100, "OK",
                Map.of("ai.token.input", "10", "ai.token.output", "5"));

        TraceDetailVO detailVo = detailOf(List.of(auxWithSecrets, legacyGen));
        SpanNodeVO auxNode = findNode(detailVo.getSpanTree(), "priv-aux");
        assertThat(auxNode.getSpanKind()).isEqualTo("RECOMMENDATION");
        assertThat(auxNode.getIoPrompt()).isNull();
        assertThat(auxNode.getIoResponse()).isNull();
        assertThat(auxNode.getAttributes()).doesNotContainKeys(
                "ai.io.prompt", "ai.io.response", "user.profile", "location.coords",
                "candidate.ids", "vector.payload", "product.text", "http.request.header.authorization");
        assertThat(auxNode.getAttributes()).containsEntry("ai.aux.kind", "RECOMMENDATION");

        String serializedCall = mapper.writeValueAsString(detailVo.getAuxModelCalls());
        assertThat(serializedCall)
                .doesNotContain("SECRET_PROMPT", "SECRET_RESPONSE", "VIP_HIGH_BALANCE",
                        "31.23,121.47", "c1,c2,c3", "0.1,0.2,0.3", "PRIVATE_PRODUCT_COPY", "Bearer secret-token");

        // Legacy span without ai.aux.* preserves exact GEN_AI classification & token breakdown.
        SpanNodeVO legacyNode = findNode(detailVo.getSpanTree(), "legacy-gen");
        assertThat(legacyNode.getSpanKind()).isEqualTo("GEN_AI");
        assertThat(legacyNode.getTokenBreakdown().getInputTokens()).isEqualTo(10);
        assertThat(legacyNode.getTokenBreakdown().getOutputTokens()).isEqualTo(5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void insightActivityExcludesAuxSpansFromExternalCallsAndTokenTrend() throws Exception {
        SpanEntity auxRerank = span(SYS, TRACE, "ir1", null, "tool:rerank", "INTERNAL", 0, 80, "OK",
                Map.of("ai.aux.kind", "RERANK", "tool.name", "rerank", "rag.retriever", "vec",
                        "ai.token.input", "55", "gen_ai.usage.input_tokens", "55"));
        SpanRepository spanRepo = mock(SpanRepository.class);
        SessionRepository sessionRepo = mock(SessionRepository.class);
        when(sessionRepo.insightSessionActivity(anyList(), any(), any())).thenReturn(List.of());
        when(sessionRepo.insightSessionDurations(anyList(), any(), any(), any(Pageable.class))).thenReturn(List.of());
        when(spanRepo.insightInvocationCandidates(anyList(), any(), any(), any(Pageable.class)))
                .thenReturn(List.of(auxRerank));
        when(spanRepo.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(anyList(), any(), any()))
                .thenReturn(List.of(auxRerank));

        // Use reflection to construct package-private InsightActivity.
        Class<?> activityClass = Class.forName("com.observability.insight.InsightActivity");
        var ctor = activityClass.getDeclaredConstructor(
                SessionRepository.class, SpanRepository.class, ObjectMapper.class);
        ctor.setAccessible(true);
        Object activity = ctor.newInstance(sessionRepo, spanRepo, mapper);
        Method read = activityClass.getDeclaredMethod("read", InsightWindow.class, List.class, Map.class);
        read.setAccessible(true);
        InsightWindow window = new InsightWindow("1h", T0.minusSeconds(3600), T0.plusSeconds(3600), "5m");
        Map<String, Object> result = (Map<String, Object>) read.invoke(activity, window, List.of(SYS), Map.of());

        Map<String, Object> external = (Map<String, Object>) result.get("external");
        assertThat((List<?>) external.get("calls")).isEmpty();
        assertThat((Map<String, Object>) result.get("token")).doesNotContainKey("trend");
    }

    @Test
    void auxModelControllerEnforcesScopeAndValidatesModelKind() {
        SpanRepository repo = mock(SpanRepository.class);
        when(repo.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(anyList(), any(), any()))
                .thenReturn(List.of(span(SYS, TRACE, "e1", null, "aux:embed", "INTERNAL", 0, 25, "OK",
                        Map.of("ai.aux.kind", "EMBEDDING", "ai.aux.input_tokens", "12"))));
        AuxModelSummaryService service = new AuxModelSummaryService(repo, mapper);
        SystemScopeService scopeService = mock(SystemScopeService.class);
        CurrentUserPrincipal principal = mock(CurrentUserPrincipal.class);
        when(scopeService.requireReadableSystems(SYS, principal)).thenReturn(List.of(SYS));
        when(scopeService.requireReadableSystems("forbidden", principal))
                .thenThrow(new AccessDeniedException("FORBIDDEN"));

        AuxModelController controller = new AuxModelController(service, scopeService);
        var single = new MockHttpServletRequest();
        single.addParameter("systemKey", SYS);
        var denied = new MockHttpServletRequest();
        denied.addParameter("systemKey", "forbidden");
        var subset = new MockHttpServletRequest();
        subset.addParameter("systemKeys", SYS, "second");
        var requested = List.of(SYS, "second");
        when(scopeService.resolveScope(argThat(parsed -> parsed != null
                        && java.util.Set.copyOf(parsed.requestedKeys()).equals(java.util.Set.copyOf(requested))),
                eq(PermissionCodes.OBS_INSIGHT_READ), eq(principal), eq(subset)))
                .thenReturn(new SystemQueryScope(null, requested, java.util.Set.copyOf(requested),
                        "SUBSET", PermissionCodes.OBS_INSIGHT_READ, 1, 1, null, null));
        ApiResponse<AuxModelSummaryVO> ok = controller.getModelCallsSummary(
                T0.minusSeconds(60), T0.plusSeconds(60), single, "EMBEDDING", principal);
        assertThat(ok.getCode()).isEqualTo(0);
        assertThat(ok.getData().dataScope()).isEqualTo("COLLECTED_CALLS");
        assertThat(ok.getData().modelKind()).isEqualTo("EMBEDDING");
        assertThat(ok.getData().groups().get("EMBEDDING").inputTokens()).isEqualTo(12L);
        assertThat(ok.getMeta()).containsKey("applied_systems");

        ApiResponse<AuxModelSummaryVO> badKind = controller.getModelCallsSummary(
                T0.minusSeconds(60), T0.plusSeconds(60), single, "INVALID_KIND", principal);
        assertThat(badKind.getCode()).isEqualTo(400);

        var narrowed = controller.getModelCallsSummary(T0.minusSeconds(60), T0.plusSeconds(60),
                subset, "ALL", principal);
        assertThat(narrowed.getMeta().get("applied_systems"))
                .isEqualTo(requested.stream().sorted().toList());
        subset.addParameter("systemKey", SYS);
        assertThatThrownBy(() -> controller.getModelCallsSummary(
                T0.minusSeconds(60), T0.plusSeconds(60), subset, "ALL", principal))
                .isInstanceOf(ScopeRequestException.class);

        assertThatThrownBy(() -> controller.getModelCallsSummary(
                T0.minusSeconds(60), T0.plusSeconds(60), denied, "ALL", principal))
                .isInstanceOf(AccessDeniedException.class);
    }
}
