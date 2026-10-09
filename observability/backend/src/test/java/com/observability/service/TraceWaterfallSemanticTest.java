package com.observability.service;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.SpanNodeVO;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.2 Trace 链路可视化统一 —— 后端语义投影单测。
 *
 * 覆盖规格《AI业务可观测落地设计规格-v1.2-Trace链路可视化统一-0826.md》：
 * - §4.4 瀑布图：按语义 spanKind（WATERFALL_SPAN_KINDS）过滤，HTTP 根不单独成行；
 * - §4.4 语义标签：Graph Run / Node / RAG / LLM 等人类可读 label；
 * - §4.3 IO：GRAPH_RUN 根 span 用 SessionTurn 回填轮次级输入/输出；
 *   原子 span 的 IO 仅来自 ai.io.prompt / ai.io.response 受控投影；
 * - §5.1 span_kind 规范化：operationName 前缀 + 属性 → 语义枚举。
 */
class TraceWaterfallSemanticTest {

    private static final String TRACE_ID = "trace-wf";

    // ── §4.4 瀑布图：语义 spanKind 过滤 ──

    @Test
    @SuppressWarnings("unchecked")
    void waterfallKeepsSemanticSpansAndDropsHttpRoot() {
        TraceQueryService service = serviceWithGraphTrace(List.of());

        TraceDetailVO vo = service.getTraceDetail(TRACE_ID);

        List<Object> waterfall = vo.getWaterfallSpans();
        assertThat(waterfall).isNotNull();

        List<String> kinds = new ArrayList<>();
        for (Object entry : waterfall) {
            Map<String, Object> ws = (Map<String, Object>) entry;
            assertThat(ws).containsKeys("spanKind", "label", "durationMs", "startOffsetMs");
            kinds.add((String) ws.get("spanKind"));
        }
        // HTTP 根（E2E 由前端总耗时条渲染）与 OTHER span 不出现在瀑布图；
        // 语义 span 按 DFS 顺序保留：GRAPH_RUN → GRAPH_NODE → GEN_AI → RAG。
        assertThat(kinds).containsExactly("GRAPH_RUN", "GRAPH_NODE", "GEN_AI", "RAG");
    }

    @Test
    @SuppressWarnings("unchecked")
    void genAiToolAndAgentEnterWaterfallUnrecognizedStaysOnTheTree() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String toolAttrs = mapper.writeValueAsString(Map.of(
                "gen_ai.span.type", "tool",
                "gen_ai.tool.name", "balance",
                "gen_ai.operation.name", "execute_tool",
                "gen_ai.input.messages", "[{\"role\":\"user\",\"content\":\"查一下余额\"}]",
                "gen_ai.usage.input_tokens", "11",
                "gen_ai.usage.output_tokens", "4"));
        String agentAttrs = mapper.writeValueAsString(Map.of("gen_ai.span.type", "agent"));
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /api/bank/chat", "SERVER", 0, 1200, "{}"),
                span("tool", "root", "balance", "INTERNAL", 10, 400, toolAttrs),
                span("agent", "root", "planner", "INTERNAL", 20, 300, agentAttrs),
                span("noise", "root", "healthcheck", "INTERNAL", 30, 5, "{}")));
        TraceQueryService service = new TraceQueryService(
                spans, mock(SessionRepository.class), mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class), mapper);

        TraceDetailVO detail = service.getTraceDetail(TRACE_ID);
        List<String> waterfallKinds = new ArrayList<>();
        for (Object entry : detail.getWaterfallSpans()) {
            waterfallKinds.add((String) ((Map<String, Object>) entry).get("spanKind"));
        }
        assertThat(waterfallKinds).contains("TOOL", "AGENT").doesNotContain("OTHER");

        SpanNodeVO noise = findSpan(detail.getSpanTree(), "noise");
        assertThat(noise).isNotNull();
        assertThat(noise.getSpanKind()).isEqualTo("OTHER");

        SpanNodeVO tool = findSpan(detail.getSpanTree(), "tool");
        assertThat(tool.getSpanKind()).isEqualTo("TOOL");
        assertThat(tool.getTokenBreakdown().getInputTokens()).isEqualTo(11);
        assertThat(tool.getTokenBreakdown().getOutputTokens()).isEqualTo(4);
    }

    @Test
    void openJiuwenJavaTokenAliasesFallbackAndDualWritesCountOnce() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String legacyUsage = mapper.writeValueAsString(Map.of(
                "gen_ai.usage.prompt_tokens", "11",
                "gen_ai.usage.completion_tokens", "4"));
        String dualWrittenUsage = mapper.writeValueAsString(Map.of(
                "gen_ai.usage.prompt_tokens", "7",
                "gen_ai.usage.completion_tokens", "3",
                "gen_ai.usage.input_tokens", "7",
                "gen_ai.usage.output_tokens", "3",
                "gen_ai.usage.total_tokens", "10"));
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /api/bank/chat", "SERVER", 0, 120, "{}"),
                span("java-legacy", "root", "llm:java-model", "CLIENT", 10, 40, legacyUsage),
                span("java-dual", "root", "llm:java-model", "CLIENT", 60, 40, dualWrittenUsage)));
        TraceQueryService service = new TraceQueryService(
                spans, mock(SessionRepository.class), mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class), mapper);

        TraceDetailVO detail = service.getTraceDetail(TRACE_ID);
        SpanNodeVO legacy = findSpan(detail.getSpanTree(), "java-legacy");
        SpanNodeVO dual = findSpan(detail.getSpanTree(), "java-dual");
        assertThat(legacy.getTokenBreakdown().getInputTokens()).isEqualTo(11);
        assertThat(legacy.getTokenBreakdown().getOutputTokens()).isEqualTo(4);
        assertThat(dual.getTokenBreakdown().getInputTokens()).isEqualTo(7);
        assertThat(dual.getTokenBreakdown().getOutputTokens()).isEqualTo(3);

        Method aggregate = TraceQueryService.class.getDeclaredMethod("aggregateTokenTotal", List.class);
        aggregate.setAccessible(true);
        assertThat((long) aggregate.invoke(service, List.of(
                span("java-legacy", "root", "llm:java-model", "CLIENT", 10, 40, legacyUsage),
                span("java-dual", "root", "llm:java-model", "CLIENT", 60, 40, dualWrittenUsage))))
                .isEqualTo(25L);
    }

    private static SpanNodeVO findSpan(List<SpanNodeVO> nodes, String spanId) {
        if (nodes == null) return null;
        for (SpanNodeVO node : nodes) {
            if (spanId.equals(node.getSpanId())) return node;
            SpanNodeVO child = findSpan(node.getChildren(), spanId);
            if (child != null) return child;
        }
        return null;
    }

    @Test
    @SuppressWarnings("unchecked")
    void waterfallLabelsAreGenericOperationNames() {
        TraceQueryService service = serviceWithGraphTrace(List.of());

        TraceDetailVO vo = service.getTraceDetail(TRACE_ID);

        List<Object> waterfall = vo.getWaterfallSpans();
        List<String> labels = new ArrayList<>();
        for (Object entry : waterfall) {
            labels.add((String) ((Map<String, Object>) entry).get("label"));
        }
        // v1.3 D4：行标签 = operation name 派生（仅剥离埋点前缀），无 L0/L1/L2 定制文案
        assertThat(labels).containsExactly("bank.transfer", "route", "qwen-max", "retrieve");
    }

    @Test
    @SuppressWarnings("unchecked")
    void waterfallRowsCarryNestingDepth() {
        TraceQueryService service = serviceWithGraphTrace(List.of());

        TraceDetailVO vo = service.getTraceDetail(TRACE_ID);

        List<Object> waterfall = vo.getWaterfallSpans();
        // v1.3 D4：depth 按树深度递增（HTTP root 不在瀑布内，run 为 0 层）
        int[] expectedDepths = {0, 1, 2, 2};
        for (int i = 0; i < waterfall.size(); i++) {
            Map<String, Object> ws = (Map<String, Object>) waterfall.get(i);
            assertThat(ws).containsKey("depth");
            assertThat(((Number) ws.get("depth")).intValue()).isEqualTo(expectedDepths[i]);
        }
    }

    // ── §4.3 IO：GRAPH_RUN 轮次级回填 ──

    @Test
    void graphRunSpanIsEnrichedWithTurnIoButNodeIsNot() {
        SessionTurn turn = new SessionTurn();
        turn.setTraceId(TRACE_ID);
        turn.setTurnNumber(1);
        turn.setUserMessage("帮我查下卡尾号8888的余额");
        turn.setAiResponse("您尾号8888的储蓄卡余额为 1,234.56 元。");
        TraceQueryService service = serviceWithGraphTrace(List.of(turn));

        TraceDetailVO vo = service.getTraceDetail(TRACE_ID);

        // 树结构：root(HTTP) → run(GRAPH_RUN) → node(GRAPH_NODE) → [llm, rag]
        SpanNodeVO root = vo.getSpanTree().get(0);
        SpanNodeVO run = root.getChildren().get(0);
        SpanNodeVO node = run.getChildren().get(0);

        // GRAPH_RUN 代表整轮业务执行 → IO 即该轮用户输入与最终回答
        assertThat(run.getIoPrompt()).isEqualTo("帮我查下卡尾号8888的余额");
        assertThat(run.getIoResponse()).isEqualTo("您尾号8888的储蓄卡余额为 1,234.56 元。");
        // GRAPH_NODE / 原子调用不做轮次级回填（IO 仅来自 ai.io.* 受控投影）
        assertThat(node.getIoPrompt()).isNull();
        assertThat(node.getIoResponse()).isNull();
    }

    // ── §4.3 IO：ai.io.* span 级受控投影 ──

    @Test
    void spanLevelIoProjectionFromAiIoAttributes() throws Exception {
        TraceQueryService service = emptyService();
        SpanEntity entity = span("llm-1", "node-1", "llm:qwen-max", "CLIENT", 60, 480,
                "{\"ai.io.prompt\":\"提炼意图\",\"ai.io.response\":\"intent=balance\","
                        + "\"gen_ai.request.model\":\"qwen-max\"}");

        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);
        SpanNodeVO vo = (SpanNodeVO) mapper.invoke(service, entity);

        assertThat(vo.getIoPrompt()).isEqualTo("提炼意图");
        assertThat(vo.getIoResponse()).isEqualTo("intent=balance");
        assertThat(vo.getSpanKind()).isEqualTo("GEN_AI");
    }

    // ── §5.1 span_kind 规范化 ──

    @Test
    void e2eFirstMsUsesL0VisibleTimeNotEarliestLlmTtft() {
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /api/bank/chat", "SERVER", 1_000_000, 2000, "{}"),
                span("l0", "root", "L0-DomainRouter", "INTERNAL", 1_000_000, 1900,
                        "{\"agent.layer\":\"L0\",\"agent.name\":\"DomainRouter\","
                                + "\"e2e.first_visible_time\":\"1000800\"}"),
                span("llm", "l0", "L0:qwen-plus", "INTERNAL", 1_000_020, 400,
                        "{\"llm.first_token_time\":\"1000120\",\"gen_ai.request.model\":\"qwen-plus\"}")));
        TraceQueryService service = new TraceQueryService(
                spans,
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
        TraceDetailVO vo = service.getTraceDetail(TRACE_ID);
        assertThat(vo.getE2eFirstMs()).isEqualTo(800L);
        assertThat(vo.getE2eFirstMs()).isNotEqualTo(120L);
    }

    @Test
    void e2eFirstMsNullWhenL0HasNoVisibleTimeEvenIfLlmTtftPresent() {
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /api/bank/chat", "SERVER", 1_000_000, 2000, "{}"),
                span("l0", "root", "agent.router L0", "INTERNAL", 1_000_005, 0,
                        "{\"agent.layer\":\"L0\",\"agent.name\":\"DomainRouter\"}"),
                span("llm", "root", "L1:qwen-plus", "INTERNAL", 1_000_020, 400,
                        "{\"llm.first_token_time\":\"1000120\",\"gen_ai.request.model\":\"qwen-plus\"}")));
        TraceQueryService service = new TraceQueryService(
                spans,
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
        assertThat(service.getTraceDetail(TRACE_ID).getE2eFirstMs()).isNull();
    }

    @Test
    void normalizeSpanKindCoversUpstreamConventions() throws Exception {
        assertSpanKind("agent.graph.run bank.transfer", "{}", "GRAPH_RUN");
        assertSpanKind("agent.graph.node route", "{}", "GRAPH_NODE");
        assertSpanKind("agent.router L0", "{}", "AGENT");
        assertSpanKind("L0-DomainRouter", "{}", "AGENT");
        assertSpanKind("L1-ContextRouter", "{}", "AGENT");
        assertSpanKind("L1-SubGraphRouter", "{}", "AGENT");
        assertSpanKind("L1-ChatService", "{}", "AGENT");
        assertSpanKind("L2-WEALTH_FILTER", "{}", "AGENT");
        assertSpanKind("L2-ORCHESTRATION", "{}", "AGENT");
        assertSpanKind("RAG:retrieve", "{}", "RAG");
        assertSpanKind("MCP:queryRate", "{}", "MCP");
        assertSpanKind("skill:transfer", "{}", "SKILL");
        assertSpanKind("llm:qwen3-8b", "{}", "GEN_AI");
        assertSpanKind("L0:qwen-plus", "{}", "GEN_AI");
        assertSpanKind("extractParams-LLM:qwen3-30b-a3b", "{}", "GEN_AI");
        assertSpanKind("ChatService-LLM:qwen3-30b-a3b", "{}", "GEN_AI");
        assertSpanKind("tool.invoke", "{}", "TOOL");
        assertSpanKind("http.post /api/bank/chat", "{}", "HTTP");
        assertSpanKind("db.query", "{}", "DB");
        assertSpanKind("POST /api/bank/chat", "{}", "OTHER");
        // 上游显式声明优先于前缀推导
        assertSpanKind("custom-op", "{\"ai.span.kind\":\"MCP\"}", "MCP");
        // 历史/演示数据的旧版枚举（ai.span.kind 显式声明）折算到 v1.2 语义枚举
        assertSpanKind("Node: route-transfer", "{\"ai.span.kind\":\"BUSINESS_NODE\"}", "GRAPH_NODE");
        assertSpanKind("L0:qwen3-8b", "{\"ai.span.kind\":\"SPRING_AI_CALL\"}", "GEN_AI");
        assertSpanKind("Graph Run: transfer-agent", "{\"ai.span.kind\":\"BUSINESS_RUN\"}", "GRAPH_RUN");
    }

    // ── §5.1 span_kind 联合判定：Dify gen_ai.span.kind ⊕ LangSmith gen_ai.span.type ──

    /**
     * Dify CE 1.17.x 写 `gen_ai.span.kind`，值域 LLM/RETRIEVER/TOOL/TASK；
     * LangSmith 写 `gen_ai.span.type`，值域 chat/execute_tool/agent。
     * 两键必须按键存在性 + 值域联合判定，互不误伤（73 §1a / 74 §D-0）。
     */
    @Test
    void difySpanKindKeyMapsFourValueDomain() throws Exception {
        assertSpanKind("dify-node-llm", "{\"gen_ai.span.kind\":\"LLM\"}", "GEN_AI");
        assertSpanKind("dify-node-retriever", "{\"gen_ai.span.kind\":\"RETRIEVER\"}", "RAG");
        assertSpanKind("dify-node-tool", "{\"gen_ai.span.kind\":\"TOOL\"}", "TOOL");
        assertSpanKind("dify-node-task", "{\"gen_ai.span.kind\":\"TASK\"}", "GRAPH_NODE");
        // 大小写不敏感（Dify 上游写大写，但契约按值域判定）
        assertSpanKind("dify-lower", "{\"gen_ai.span.kind\":\"retriever\"}", "RAG");
        // 值域外的 token 不得被硬套成 Dify 语义：留在树上是 OTHER
        assertSpanKind("dify-unknown", "{\"gen_ai.span.kind\":\"SOMETHING_ELSE\"}", "OTHER");
    }

    /** LangSmith 值域写入 Dify 的键时不得被误判（反之亦然）。 */
    @Test
    void spanKindKeysDoNotMisfireAcrossFrameworks() throws Exception {
        // LangSmith 的值写进 LangSmith 的键 → 正常映射（回归）
        assertSpanKind("ls-chat", "{\"gen_ai.span.type\":\"chat\"}", "GEN_AI");
        assertSpanKind("ls-execute-tool", "{\"gen_ai.span.type\":\"execute_tool\"}", "TOOL");
        assertSpanKind("ls-agent", "{\"gen_ai.span.type\":\"agent\"}", "AGENT");
        // Dify 的值域 token 写进 LangSmith 的键 → 同样落在同一语义桶（值域并集，不冲突）
        assertSpanKind("ls-retriever", "{\"gen_ai.span.type\":\"retriever\"}", "RAG");
        // Dify 的键写 LangSmith 风格的值 → 不被 Dify 判定认领，回落到 type/op 推导，最终 OTHER
        assertSpanKind("cross", "{\"gen_ai.span.kind\":\"execute_tool\"}", "OTHER");
    }

    /** 两键同时存在：gen_ai.span.kind 优先（上游不应出现，出现即告警）。 */
    @Test
    void difyKindWinsWhenBothKeysPresent() throws Exception {
        assertSpanKind("both",
                "{\"gen_ai.span.kind\":\"RETRIEVER\",\"gen_ai.span.type\":\"chat\"}", "RAG");
    }

    /** Dify span 必须进瀑布：kind 联合判定后不得落 OTHER（DFY4）。 */
    @Test
    @SuppressWarnings("unchecked")
    void difySpansEnterWaterfall() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String llm = mapper.writeValueAsString(Map.of(
                "gen_ai.span.kind", "LLM",
                "gen_ai.request.model", "qwen-plus",
                "input.value", "查一下我的账户余额",
                "output.value", "您的可用余额为 12500.00 元"));
        String retriever = mapper.writeValueAsString(Map.of(
                "gen_ai.span.kind", "RETRIEVER",
                "input.value", "积分兑换规则"));
        String task = mapper.writeValueAsString(Map.of("gen_ai.span.kind", "TASK"));
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /v1/chat-messages", "SERVER", 0, 900, "{}"),
                span("task", "root", "workflow-node", "INTERNAL", 10, 800, task),
                span("llm", "task", "llm-node", "INTERNAL", 20, 500, llm),
                span("retriever", "task", "knowledge-retrieval", "INTERNAL", 30, 120, retriever)));
        TraceQueryService service = new TraceQueryService(
                spans, mock(SessionRepository.class), mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class), mapper);

        TraceDetailVO detail = service.getTraceDetail(TRACE_ID);
        List<String> waterfallKinds = new ArrayList<>();
        for (Object entry : detail.getWaterfallSpans()) {
            waterfallKinds.add((String) ((Map<String, Object>) entry).get("spanKind"));
        }
        // DB 侧有数、页面不能空：三种 Dify 值域各有代表进瀑布，OTHER 为 0
        assertThat(waterfallKinds).contains("GRAPH_NODE", "GEN_AI", "RAG").doesNotContain("OTHER");
    }

    // ── fixtures ──

    private void assertSpanKind(String operationName, String attributes, String expected) throws Exception {
        TraceQueryService service = emptyService();
        SpanEntity entity = span("s-" + Math.abs(operationName.hashCode()), null, operationName,
                "INTERNAL", 0, 10, attributes);
        Method mapper = TraceQueryService.class.getDeclaredMethod("entityToVO", SpanEntity.class);
        mapper.setAccessible(true);
        SpanNodeVO vo = (SpanNodeVO) mapper.invoke(service, entity);
        assertThat(vo.getSpanKind())
                .as("operationName=%s attrs=%s", operationName, attributes)
                .isEqualTo(expected);
    }

    private TraceQueryService emptyService() {
        return new TraceQueryService(
                mock(SpanRepository.class),
                mock(SessionRepository.class),
                mock(SessionTurnRepository.class),
                mock(RedisMetricsService.class),
                new ObjectMapper());
    }

    /**
     * 构造一条 Graph 业务 trace：
     * root(POST /api/bank/chat, SERVER) → run(agent.graph.run, GRAPH_RUN)
     *   → node(agent.graph.node route, GRAPH_NODE) → llm(llm:qwen-max, GEN_AI)
     *                                                → rag(RAG:retrieve, RAG)
     */
    private TraceQueryService serviceWithGraphTrace(List<SessionTurn> turns) {
        SpanRepository spans = mock(SpanRepository.class);
        when(spans.findByTraceIdOrderByStartTimeAsc(TRACE_ID)).thenReturn(List.of(
                span("root", null, "POST /api/bank/chat", "SERVER", 0, 1400, "{}"),
                span("run", "root", "agent.graph.run bank.transfer", "INTERNAL", 20, 1360,
                        "{\"ai.span.kind\":\"GRAPH_RUN\",\"graph.id\":\"bank.transfer\","
                                + "\"graph.run.id\":\"run-1\"}"),
                span("node", "run", "agent.graph.node route", "INTERNAL", 40, 500,
                        "{\"ai.span.kind\":\"GRAPH_NODE\",\"graph.node.id\":\"route\","
                                + "\"graph.node.outcome\":\"OK\"}"),
                span("llm", "node", "llm:qwen-max", "CLIENT", 60, 480,
                        "{\"gen_ai.request.model\":\"qwen-max\"}"),
                span("rag", "node", "RAG:retrieve", "CLIENT", 100, 200,
                        "{\"rag.doc.count\":\"5\"}")));

        SessionTurnRepository turnRepo = mock(SessionTurnRepository.class);
        for (SessionTurn turn : turns) {
            turn.setSystemKey("mbank-demo");
            turn.setProducer("mobile-ai-bank-agent");
            turn.setSessionId("waterfall-session");
        }
        when(turnRepo.findBySystemKeyAndProducerAndSessionIdAndTraceId(
                "mbank-demo", "mobile-ai-bank-agent", "waterfall-session", TRACE_ID)).thenReturn(turns);

        TraceQueryService service = new TraceQueryService(spans, mock(SessionRepository.class), turnRepo,
                mock(RedisMetricsService.class), new ObjectMapper());
        com.observability.ingest.SystemDirectory directory = mock(com.observability.ingest.SystemDirectory.class);
        when(directory.systemKeyForProducer("mobile-ai-bank-agent"))
                .thenReturn(java.util.Optional.of("mbank-demo"));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "systemDirectory", directory);
        return service;
    }

    private static SpanEntity span(String id, String parent, String operation, String kind,
                                   long startMs, long durationMs, String attributes) {
        SpanEntity entity = new SpanEntity();
        entity.setTraceId(TRACE_ID);
        entity.setSystemKey("mbank-demo");
        entity.setServiceName("mobile-ai-bank-agent");
        entity.setSpanId(id);
        entity.setParentSpanId(parent);
        entity.setOperationName(operation);
        entity.setKind(kind);
        entity.setStartTime(Instant.ofEpochMilli(startMs));
        entity.setEndTime(Instant.ofEpochMilli(startMs + durationMs));
        entity.setDurationMs(durationMs);
        entity.setStatusCode("OK");
        try {
            var attrs = new ObjectMapper().readTree(attributes);
            ((com.fasterxml.jackson.databind.node.ObjectNode) attrs).put("session_id", "waterfall-session");
            entity.setAttributes(attrs.toString());
        } catch (Exception invalidFixture) {
            throw new IllegalArgumentException(invalidFixture);
        }
        return entity;
    }
}
