package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.TraceListVO;
import com.observability.dto.TraceDetailVO;
import com.observability.model.SpanEntity;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 六轮：Trace 列表 E2E 耗时 = HTTP 根时长；Agents = 最终 L2（多意图 Transfer+Chat）。
 */
class TraceQueryServiceListProjectionTest {

    @Test
    void listKeepsFinalEntryIntentSeparateFromRouterHistory() throws Exception {
        var root = span("root", null, "HTTP", "workflow.input", 1, 300, "{\"intent\":\"UNSUPPORTED\"}");
        var first = span("domain", "root", "AGENT", "L0-DomainRouter", 2, 10, "{\"intent\":\"CHAT\"}");
        var last = span("sub", "root", "AGENT", "L1-SubGraphRouter", 13, 20, "{\"intent\":\"UNKNOWN\"}");
        var row = listVo(List.of(root, first, last));
        assertEquals("UNSUPPORTED", row.getFinalIntent());
        assertEquals("CHAT->UNKNOWN", row.getIntentSequence());
        assertEquals(null, listVo(List.of(root, first, last,
                span("other", null, "HTTP", "workflow.input", 50, 10, null))).getFinalIntent());
    }

    private void assertDurationPair(List<SpanEntity> spans, Long expected, String reason) throws Exception {
        TraceListVO list = listVo(spans);
        TraceDetailVO detail = detailVo(spans);
        assertEquals(expected, list.getDurationMs(), "list has hand-derived duration");
        assertEquals(expected, detail.getTotalDurationMs(), "detail has hand-derived duration");
        assertEquals(reason, list.getDurationReason());
        assertEquals(reason, detail.getDurationReason());
        assertEquals(expected == null ? "UNAVAILABLE" : "AVAILABLE", list.getDurationStatus());
        assertEquals(list.getDurationStatus(), detail.getDurationStatus());
    }

    @Test
    void multipleRootsKeepFirstRootPolicyInBothProjections() throws Exception {
        assertDurationPair(List.of(span("first", null, "SERVER", "http.first", 1000, 100),
                span("model", "first", "GEN_AI", "llm.model", 1010, 20),
                span("second", null, "SERVER", "http.second", 1200, 500)), 100L, "ROOT_DURATION");
    }

    @Test
    void zeroParentIsAnExplicitRootInBothProjections() throws Exception {
        assertDurationPair(List.of(span("http", "0000000000000000", "SERVER", "http.request", 1000, 700),
                span("model", "http", "GEN_AI", "llm.model", 1100, 100)), 700L, "ROOT_DURATION");
    }

    @Test
    void markedRootMayOnlyFallBackToCompleteBusinessEnvelopeInBothProjections() throws Exception {
        SpanEntity root = span("http", null, "SERVER", "http.request", 1000, -10);
        root.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        assertDurationPair(List.of(root,
                span("l1", "http", "INTERNAL", "L1:business", 1010, 100),
                span("l2", "l1", "INTERNAL", "L2:business", 1120, 40)), 150L, "BUSINESS_ENVELOPE");
        assertEquals(-10L, root.getDurationMs(), "raw marked root is not repaired");
    }

    @Test
    void reroutedL0ChainsRetainTheirActualHttpParentInBothProjections() throws Exception {
        assertDurationPair(List.of(span("http", null, "SERVER", "http.request", 1000, 1000),
                span("old-l0", "http", "INTERNAL", "L0:router", 1010, 100),
                span("old-l1", "old-l0", "INTERNAL", "L1:old", 1020, 80),
                span("new-http", null, "SERVER", "http.next", 1400, 400),
                span("new-l0", "new-http", "INTERNAL", "L0:router", 1500, 200),
                span("new-l1", "new-l0", "INTERNAL", "L1:new", 1510, 100)), 400L, "ROOT_DURATION");
    }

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

    private TraceDetailVO detailVo(List<SpanEntity> spans) throws Exception {
        Method assembler = TraceQueryService.class.getDeclaredMethod("assembleTraceDetail", String.class, List.class);
        assembler.setAccessible(true);
        return (TraceDetailVO) assembler.invoke(svc, "t-list", spans);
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
    void clockMarkedPositiveRootIsUnavailableInListJustLikeDetail() throws Exception {
        long at = 1_000_000L;
        SpanEntity root = span("http", null, "SERVER", "http.request", at, 517);
        root.setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");
        SpanEntity chain = span("chain", "http", "AGENT", "chain.demo-react-agent", at + 83, 458);
        chain.setClockSkewReason("CLOCK_SKEW_OUT_OF_ORDER");
        TraceListVO vo = listVo(List.of(root, chain,
                span("model", "chain", "GEN_AI", "llm.native-local-model", at + 86, 452)));
        assertNull(vo.getDurationMs());
        assertEquals("UNAVAILABLE", vo.getDurationStatus());
        assertEquals("CLOCK_SKEW", vo.getDurationReason());
        assertEquals(517L, root.getDurationMs());
    }

    @Test
    void genuineZeroRootCannotBeReplacedByBusinessEnvelope() throws Exception {
        long at = 1_000_000L;
        TraceListVO vo = listVo(List.of(span("http", null, "SERVER", "http.request", at, 0),
                span("model", "http", "GEN_AI", "llm.native-local-model", at, 50)));
        assertEquals(0L, vo.getDurationMs());
        assertEquals("ROOT_DURATION", vo.getDurationReason());
    }

    @Test
    void negativeRootAndTechnicalChildDoNotProduceListE2e() throws Exception {
        long at = 1_000_000L;
        SpanEntity root = span("http", null, "SERVER", "http.request", at, -100);
        root.setClockSkewReason("CLOCK_SKEW_NEGATIVE_DURATION");
        TraceListVO vo = listVo(List.of(root,
                span("model", "http", "GEN_AI", "llm.native-local-model", at, 50)));
        assertNull(vo.getDurationMs());
        assertEquals("CLOCK_SKEW", vo.getDurationReason());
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
    void dispatchOwnsWorkflowAndNestedGraphsButNotSiblingAgents() throws Exception {
        long t = 1_000_000L;
        var root = span("http", null, "SERVER", "POST /chat", t, 800);
        var agent = span("agent", "http", "AGENT", "L2:Router catalog", t, 500,
                "{\"ai.agent.name\":\"catalog_search\"}");
        var run = span("graph", "agent", "GRAPH_RUN", "agent.graph.run Catalog", t, 450);
        var node = span("step", "graph", "GRAPH_NODE", "step", t, 50);
        var child = span("child", "step", "GRAPH_RUN", "agent.graph.run Profile", t, 20);
        assertEquals("CatalogSearch", listVo(List.of(root, agent, run, node, child)).getAgentChain());
        var other = span("other", "http", "AGENT", "L2-Transfer", t + 520, 70);
        assertEquals("CatalogSearch+Transfer", listVo(List.of(root, agent, run, node, child, other)).getAgentChain());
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
        assertEquals(1, vo.getLlmCalls());
        assertEquals(3150L, vo.getDurationMs());
    }

    @Test
    void firstContextSwitchWithinSameDomainDoesNotInventBusinessSwitch() throws Exception {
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
        assertEquals("TRANSFER", vo.getIntent()); // first/same-domain Context control is not a domain transition
    }

    @Test
    void actualDifferentDomainsKeepSwitchAndRepeatedRoutesStayOrdered() throws Exception {
        long t0=1_000_000L;
        var spans=List.of(
            span("root",null,"SERVER","HTTP POST /api/bank/chat",t0,1000),
            span("a","root","INTERNAL","L0-DomainRouter",t0+1,1,"{\"intent\":\"TRANSFER\"}"),
            span("b","root","INTERNAL","L1-ContextRouter",t0+2,1,"{\"intent\":\"SWITCH\"}"),
            span("c","root","INTERNAL","L1-SubGraphRouter",t0+3,1,"{\"intent\":\"WEALTH\"}"),
            span("d","root","INTERNAL","L0-DomainRouter",t0+4,1,"{\"intent\":\"TRANSFER\"}"));
        assertEquals("TRANSFER->SWITCH->WEALTH->TRANSFER",listVo(spans).getIntent());
    }

    @Test
    void switchWithoutBusinessDomainEvidenceRemainsUnidentified() throws Exception {
        long t0=1_000_000L;
        assertEquals("未识别",listVo(List.of(
            span("root",null,"SERVER","HTTP POST /api/bank/chat",t0,1000),
            span("c","root","INTERNAL","L1-ContextRouter",t0+1,1,"{\"intent\":\"SWITCH\"}"))).getIntent());
    }

    @Test
    void unknownNextIntentCannotProveACrossDomainSwitch() throws Exception {
        long t0=1_000_000L;
        assertEquals("TRANSFER->UNKNOWN",listVo(List.of(
            span("root",null,"SERVER","HTTP POST /api/bank/chat",t0,1000),
            span("a","root","INTERNAL","L0-DomainRouter",t0+1,1,"{\"intent\":\"TRANSFER\"}"),
            span("b","root","INTERNAL","L1-ContextRouter",t0+2,1,"{\"intent\":\"SWITCH\"}"),
            span("c","root","INTERNAL","L1-SubGraphRouter",t0+3,1,"{\"intent\":\"UNKNOWN\"}"))).getIntent());
    }

    @Test
    void actualAccountAndSpringCapturedRoutingReplay() throws Exception {
        String fixtures=System.getProperty("routing.fixture.root");
        ObjectMapper mapper=new ObjectMapper();
        var output=new java.util.LinkedHashMap<String,Object>();
        for(String name:List.of("account","spring-account","spring")) {
            var capture=mapper.readTree(getClass().getResourceAsStream("/routing-presentation/"+name+"-trace.json")).get("data");
            var offsets=new java.util.HashMap<String,Long>();
            for(var row:capture.get("waterfallSpans")) offsets.put(row.get("spanId").asText(),row.get("startOffsetMs").asLong());
            var spans=new java.util.ArrayList<SpanEntity>();
            for(var row:capture.get("collectedSpans")) {
                String parent=row.path("parentSpanId").isNull()?null:row.path("parentSpanId").asText(null);
                spans.add(span(row.get("spanId").asText(),parent,row.path("kind").asText("INTERNAL"),row.get("operationName").asText(),
                    capture.get("traceStartEpochMs").asLong()+offsets.getOrDefault(row.get("spanId").asText(),0L),row.path("durationMs").asLong(),mapper.writeValueAsString(row.get("attributes"))));
            }
            Method summary=TraceQueryService.class.getDeclaredMethod("buildTraceSummaryFromSpans",List.class);summary.setAccessible(true);
            String[] result=(String[])summary.invoke(svc,spans);
            if(!name.equals("spring")) assertEquals("BILL_QUERY",result[0]);
            else assertEquals(capture.get("intent").asText(),result[0]);
            if (!name.equals("spring")) {
                TraceListVO list = listVo(spans);
                assertEquals("BILL_QUERY", list.getIntent(), "existing intent filter value stays unchanged");
                assertEquals("BILL_QUERY->BILL_ACCOUNT_QUERY", list.getIntentSequence(),
                        "the display sequence retains the L0 domain and L1 subgraph intent");
                output.put(name, java.util.Map.of("traceId", capture.get("traceId").asText(), "intent", list.getIntent(),
                        "intentSequence", list.getIntentSequence(), "agentChain", result[1] == null ? "" : result[1],
                        "source", "EXISTING_CAPTURE_ROUTING_PROJECTION_ONLY_NOT_NATIVE_INGEST"));
            } else {
                output.put(name, java.util.Map.of("traceId", capture.get("traceId").asText(), "intent", result[0],
                        "agentChain", result[1] == null ? "" : result[1],
                        "source", "EXISTING_CAPTURE_ROUTING_PROJECTION_ONLY_NOT_NATIVE_INGEST"));
            }
        }
        if(fixtures!=null) java.nio.file.Files.writeString(java.nio.file.Path.of(fixtures,"actual-replay-output.json"),mapper.writerWithDefaultPrettyPrinter().writeValueAsString(output));
    }

    @Test
    void intentSequenceUsesRoutingAttributesWithoutChangingFilterIntent() throws Exception {
        long t0 = 1_000_000L;
        TraceListVO vo = listVo(List.of(
                span("root", null, "SERVER", "HTTP POST /api/bank/chat", t0, 100,
                        "{\"intent\":\"BILL_QUERY\"}"),
                span("l0", "root", "INTERNAL", "L0-DomainRouter", t0 + 1, 1,
                        "{\"routing.domain\":\"BILL\"}"),
                span("context", "root", "INTERNAL", "L1-ContextRouter", t0 + 2, 1,
                        "{\"routing.decision\":\"SWITCH\"}"),
                span("subgraph", "root", "INTERNAL", "L1-SubGraphRouter", t0 + 3, 1,
                        "{\"routing.intent\":\"BILL_ACCOUNT_QUERY\"}")));
        assertEquals("BILL_QUERY", vo.getIntent());
        assertEquals("BILL_QUERY->BILL_ACCOUNT_QUERY", vo.getIntentSequence());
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
    void continuationUsesSkillOwnerOrActualRouterNames() throws Exception {
        var router = span("a", null, "INTERNAL", "L1-ContextRouter", 1000, 10);
        var skill = span("b", null, "INTERNAL", "skill:confirmation", 1011, 30,
                "{\"agent.name\":\"WEALTH_PURCHASE\",\"agent.layer\":\"L2\"}");
        assertEquals("WealthPurchase", listVo(List.of(router, skill)).getAgentChain());
        Method assembler = TraceQueryService.class.getDeclaredMethod("assembleTraceDetail", String.class, List.class);
        assembler.setAccessible(true);
        TraceDetailVO detail = (TraceDetailVO) assembler.invoke(svc, "t-list", List.of(router, skill));
        assertEquals("WealthPurchase", detail.getAgentChain());
        assertEquals("ContextRouter", listVo(List.of(router)).getAgentChain());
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

    @ParameterizedTest
    @CsvSource({
            "INTERNAL, false, ERROR, false",
            "INTERNAL, true, ERROR, false",
            "CLIENT, false, OK, true",
            "CLIENT, true, OK, true"
    })
    void onlyLaterSuccessfulClientSpanRecoversSameOperation(String candidateKind, boolean useHttpStatus,
                                                             String expectedStatus, boolean expectedRecovery) {
        SpanEntity root = span("root", null, "SERVER", "http.request", 1000, 500);
        SpanEntity parent = span("parent", "root", "INTERNAL", "L0-DomainRouter", 1050, 400);
        SpanEntity failed = span("failed", "parent", "CLIENT", "POST", 1100, 100);
        failed.setStatusCode("ERROR");
        SpanEntity candidate = span("later", "parent", candidateKind, "POST", 1250, 100);
        if (useHttpStatus) {
            candidate.setStatusCode("UNSET");
            candidate.setAttributes("{\"http.response.status_code\":\"200\"}");
        }

        assertAll(
                () -> assertRetryProjection(List.of(root, parent, failed, candidate), expectedStatus, expectedRecovery),
                () -> assertRetryProjection(List.of(root, parent, candidate, failed), expectedStatus, expectedRecovery),
                () -> assertEquals("ERROR", failed.getStatusCode()));
    }

    private void assertRetryProjection(List<SpanEntity> spans, String expectedStatus, boolean expectedRecovery)
            throws Exception {
        TraceListVO list = listVo(spans);
        TraceDetailVO detail = detailVo(spans);
        assertAll(
                () -> assertEquals(expectedStatus, list.getStatusCode(), "list status"),
                () -> assertEquals(expectedRecovery, list.isRetryRecovered(), "list recovery flag"),
                () -> assertEquals(expectedStatus, detail.getStatusCode(), "detail status"));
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
