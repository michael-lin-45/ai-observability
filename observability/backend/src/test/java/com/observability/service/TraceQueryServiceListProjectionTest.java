package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 六轮：Trace 列表 E2E 耗时 = HTTP 根时长；Agents = 最终 L2（多意图 Transfer+Chat）。
 */
class TraceQueryServiceListProjectionTest {

    private final TraceQueryService svc = new TraceQueryService(
            mock(SpanRepository.class), mock(SessionRepository.class), mock(SessionTurnRepository.class),
            mock(RedisMetricsService.class), new ObjectMapper());

    private static SpanEntity span(String id, String parent, String kind, String op,
                                   long startMs, long durMs) {
        return span(id, parent, kind, op, startMs, durMs, null);
    }

    private static SpanEntity span(String id, String parent, String kind, String op,
                                   long startMs, long durMs, String attributesJson) {
        SpanEntity e = new SpanEntity();
        e.setTraceId("t-list");
        e.setSpanId(id);
        e.setParentSpanId(parent);
        e.setKind(kind);
        e.setOperationName(op);
        e.setStartTime(Instant.ofEpochMilli(startMs));
        e.setEndTime(Instant.ofEpochMilli(startMs + durMs));
        e.setDurationMs(durMs);
        e.setStatusCode("OK");
        if (attributesJson != null) {
            e.setAttributes(attributesJson);
        }
        return e;
    }

    @SuppressWarnings("unchecked")
    private TraceListVO listVo(List<SpanEntity> spans) throws Exception {
        Method m = TraceQueryService.class.getDeclaredMethod("buildTraceListVOFromSpans", List.class);
        m.setAccessible(true);
        return (TraceListVO) m.invoke(svc, spans);
    }

    private boolean retryRecovered(TraceListVO vo) {
        try {
            Method getter = TraceListVO.class.getMethod("isRetryRecovered");
            return Boolean.TRUE.equals(getter.invoke(vo));
        } catch (ReflectiveOperationException | ClassCastException ignored) {
            return false;
        }
    }

    @Test
    void listDurationIsHttpRootE2eNotBusinessWindow() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 1880),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 166, 1350),
                span("l1", "http", "INTERNAL", "L1-SubGraphRouter", t0 + 493, 780)
        );
        TraceListVO vo = listVo(spans);
        assertNotNull(vo);
        assertEquals(1880L, vo.getDurationMs());
    }

    @Test
    void listAgentsIsGraphRunName() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 5000),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0, 4800),
                span("l1", "http", "INTERNAL", "L1-SubGraphRouter", t0 + 10, 3300),
                span("g", "http", "INTERNAL", "agent.graph.run TransferGraph", t0 + 3400, 1400)
        );
        TraceListVO vo = listVo(spans);
        assertEquals("Transfer", vo.getAgentChain());
        assertEquals(5000L, vo.getDurationMs());
    }

    @Test
    void listAgentsChatServiceWhenNoGraph() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 3150),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0, 3150),
                span("l1", "http", "INTERNAL", "L1-ChatService", t0 + 1600, 1470),
                span("llm", "l1", "INTERNAL", "ChatService-LLM:qwen3-30b-a3b", t0 + 1610, 1400)
        );
        TraceListVO vo = listVo(spans);
        assertEquals("Chat", vo.getAgentChain());
        assertEquals(3150L, vo.getDurationMs());
    }

    @Test
    void listIntentJoinsRouterStepsInTimeOrder() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 1880),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 10, 20,
                        "{\"intent\":\"TRANSFER\",\"routing.mode\":\"deterministic\"}"),
                span("l1c", "http", "INTERNAL", "L1-ContextRouter", t0 + 40, 5,
                        "{\"intent\":\"SWITCH\",\"routing.mode\":\"short_circuit\"}"),
                span("l1s", "http", "INTERNAL", "L1-SubGraphRouter", t0 + 50, 400,
                        "{\"intent\":\"TRANSFER\",\"routing.mode\":\"llm\"}")
        );
        TraceListVO vo = listVo(spans);
        assertEquals("TRANSFER->SWITCH->TRANSFER", vo.getIntent());
    }

    @Test
    void listIntentForOrchestrationWithoutL1IsOrchestration() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 4200),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 8, 40,
                        "{\"intent\":\"ORCHESTRATION\",\"routing.mode\":\"deterministic\"}"),
                span("llm", "http", "INTERNAL", "qwen3-30b-a3b-LLM:qwen3-30b-a3b", t0 + 80, 900),
                span("g1", "http", "INTERNAL", "agent.graph.run AccountBalanceGraph", t0 + 1000, 800),
                span("g2", "http", "INTERNAL", "agent.graph.run WealthPurchaseGraph", t0 + 1900, 2200)
        );
        TraceListVO vo = listVo(spans);
        assertEquals("ORCHESTRATION", vo.getIntent());
        assertEquals("AccountBalance+WealthPurchase", vo.getAgentChain());
    }

    @Test
    void listAgentsJoinsTransferAndChat() throws Exception {
        long t0 = 1_000_000L;
        List<SpanEntity> spans = List.of(
                span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 4200),
                span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 8, 40),
                span("g", "http", "INTERNAL", "agent.graph.run TransferGraph", t0 + 200, 1800),
                span("chat", "http", "INTERNAL", "L1-ChatService", t0 + 2100, 900)
        );
        TraceListVO vo = listVo(spans);
        assertEquals("Transfer+Chat", vo.getAgentChain());
    }

    @Test
    void recoveredLlmClientErrorKeepsTraceNormalAndMarksRecovery() throws Exception {
        long t0 = 1_000_000L;
        SpanEntity root = span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 22_000,
                "{\"http.response.status_code\":\"200\"}");
        root.setStatusCode("UNSET");
        SpanEntity l0 = span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 10, 21_500,
                "{\"intent\":\"WEALTH\"}");
        l0.setStatusCode("UNSET");
        SpanEntity llm = span("llm", "l0", "INTERNAL", "DomainRouter-LLM:qwen3.5-35b-a3b", t0 + 20, 21_000);
        llm.setStatusCode("UNSET");

        SpanEntity failedAttempt = span("failed", "llm", "CLIENT", "POST", t0 + 100, 19_237);
        failedAttempt.setStatusCode("ERROR");
        failedAttempt.setAttributes("{}");
        SpanEntity recoveredAttempt = span("retry", "llm", "CLIENT", "POST", t0 + 19_500, 809,
                "{\"http.response.status_code\":\"200\"}");
        recoveredAttempt.setStatusCode("UNSET");

        TraceListVO vo = listVo(List.of(root, l0, llm, failedAttempt, recoveredAttempt));

        assertEquals("OK", vo.getStatusCode());
        assertTrue(retryRecovered(vo));
    }

    @Test
    void unrecoveredLlmClientErrorKeepsTraceAbnormal() throws Exception {
        long t0 = 1_000_000L;
        SpanEntity root = span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 20_000,
                "{\"http.response.status_code\":\"200\"}");
        root.setStatusCode("UNSET");
        SpanEntity l0 = span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 10, 19_500,
                "{\"intent\":\"WEALTH\"}");
        l0.setStatusCode("UNSET");
        SpanEntity llm = span("llm", "l0", "INTERNAL", "DomainRouter-LLM:qwen3.5-35b-a3b", t0 + 20, 19_300);
        llm.setStatusCode("UNSET");
        SpanEntity failedAttempt = span("failed", "llm", "CLIENT", "POST", t0 + 100, 19_237);
        failedAttempt.setStatusCode("ERROR");
        failedAttempt.setAttributes("{}");

        TraceListVO vo = listVo(List.of(root, l0, llm, failedAttempt));

        assertEquals("ERROR", vo.getStatusCode());
        assertFalse(retryRecovered(vo));
    }

    @Test
    void failedRootRequestOverridesRecoveredChildAttempt() throws Exception {
        long t0 = 1_000_000L;
        SpanEntity root = span("http", null, "SERVER", "HTTP POST /api/bank/chat", t0, 22_000,
                "{\"http.response.status_code\":\"500\"}");
        root.setStatusCode("UNSET");
        SpanEntity l0 = span("l0", "http", "INTERNAL", "L0-DomainRouter", t0 + 10, 21_500,
                "{\"intent\":\"WEALTH\"}");
        l0.setStatusCode("UNSET");
        SpanEntity llm = span("llm", "l0", "INTERNAL", "DomainRouter-LLM:qwen3.5-35b-a3b", t0 + 20, 21_000);
        llm.setStatusCode("UNSET");
        SpanEntity failedAttempt = span("failed", "llm", "CLIENT", "POST", t0 + 100, 19_237);
        failedAttempt.setStatusCode("ERROR");
        SpanEntity recoveredAttempt = span("retry", "llm", "CLIENT", "POST", t0 + 19_500, 809,
                "{\"http.response.status_code\":\"200\"}");
        recoveredAttempt.setStatusCode("UNSET");

        TraceListVO vo = listVo(List.of(root, l0, llm, failedAttempt, recoveredAttempt));

        assertEquals("ERROR", vo.getStatusCode());
        assertFalse(retryRecovered(vo));
    }
}
