package com.observability.insight;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.BusinessEvent;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.BusinessEventRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionFactEvent;
import com.observability.session.SessionFactEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"})
class InsightActivityPersistenceTest {
    private static final Instant CLOSE = Instant.parse("2026-12-02T12:00:00Z");
    private static final InsightWindow WINDOW = InsightWindow.of("30m", CLOSE);
    @Autowired SessionRepository sessions;
    @Autowired SessionTurnRepository turns;
    @Autowired SpanRepository spans;
    @Autowired BusinessEventRepository events;
    @Autowired SessionFactEventRepository facts;

    @Test
    void distinguishesFallbackFromChatAndUsesLatestTerminalResult() {
        var first = new com.observability.model.BusinessEvent();
        first.setEventType("mbank_turn_outcome"); first.setSessionId("s"); first.setTurnId("t"); first.setResult("fallback");
        var next = new com.observability.model.BusinessEvent();
        next.setEventType("mbank_turn_outcome"); next.setSessionId("s"); next.setTurnId("t"); next.setResult("chitchat");
        assertThat(com.observability.metrics.BusinessEventFunnelQuery.answerOutcomes(List.of(first)).fallback()).isEqualTo(1L);
        assertThat(com.observability.metrics.BusinessEventFunnelQuery.answerOutcomes(List.of(first, next)).fallback()).isZero();
        next.setResult("fallback_or_chitchat");
        assertThat(com.observability.metrics.BusinessEventFunnelQuery.answerOutcomes(List.of(next))).isNull();
    }

    @Test
    void modelEndpointsUseTheSameClosedWindowAndScopeForFullSessionIdentityAndCalls() {
        insertSession("visible", "a", "reused", 100, 5);
        insertSession("visible", "b", "reused", 105, 5);
        insertSession("private", "a", "reused", 100, 5);
        insertSession("visible", "b", "after-close", 0, -5);
        insertTurn("visible", "a", "reused", 50, "answer");
        insertTurn("visible", "b", "reused", -1, "late");
        insertTurn("private", "a", "reused", 25, "private");
        insertSpan("visible", "a", "RAG:retrieve", 100, 82, "UNSET", "RAG", "{\"rag.outcome\":\"hit\"}");
        insertSpan("visible", "b", "tool.run_balance_workflow", 98, 115, "ERROR");
        insertSpan("private", "c", "RAG:retrieve", 101, 5, "ERROR");
        insertSpan("visible", "d", "RAG:retrieve", 0, 10, "ERROR");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper())
                .read(WINDOW, List.of("visible"), Map.of("external", Map.of()));
        var funnel = (Map<?, ?>) observations.get("funnel");
        assertThat(funnel.get("cohort")).isEqualTo(List.of(new InsightActivity.Cohort("visible", 2, 1, 1, 1)));
        assertThat(funnel.get("incompleteReplies")).isEqualTo(new InsightActivity.IncompleteReplies(2, 1,
                List.of(new InsightActivity.ProfileBucket("UNRECORDED", 1)),
                List.of(new InsightActivity.ProfileBucket("NO_TURN", 1)),
                List.of(new InsightActivity.ProfileBucket("0", 1))));
        assertThat(observations.get("external")).isEqualTo(Map.of("calls", List.of(
                new InsightActivity.Invocation("visible", "RAG", "RAG:retrieve", 1, 1, 0, 1, 82L, 1),
                new InsightActivity.Invocation("visible", "TOOL", "tool.run_balance_workflow", 1, 0, 1, 1, 115L, 1)),
                "failureTraces", List.of(new InsightActivity.FailedInvocation(
                        "visible", "TOOL", "tool.run_balance_workflow", List.of("0".repeat(31) + "b")))));
    }

    @Test
    void countsInvocationKindsDeclaredBySpanAttributesWithoutAnOperationPrefix() {
        insertSpan("visible", "a", "customerLookup", 100, 10, "OK", "CLIENT", "{\"ai.span.kind\":\"MCP\"}");
        insertSpan("visible", "b", "mortgageGuide", 99, 20, "OK", "INTERNAL", "{\"ai.span.kind\":\"sKiLl\"}");
        insertSpan("visible", "c", "dify-node-tool", 98, 30, "ERROR", "INTERNAL", "{\"gen_ai.span.kind\":\"TOOL\"}");
        insertSpan("visible", "d", "searchProducts", 97, 40, "OK", "CLIENT", "{\"ai.span.kind\":\"RAG\"}");
        insertSpan("visible", "e", "findBalance", 96, 50, "OK", "INTERNAL", "{\"ai.span.kind\":\"TOOL\"}");
        insertSpan("visible", "f", "unrelated", 95, 60, "OK", "INTERNAL", "{\"other\":\"TOOL\"}");
        insertSpan("private", "1", "privateLookup", 94, 70, "OK", "CLIENT", "{\"ai.span.kind\":\"MCP\"}");
        insertSpan("visible", "2", "afterClose", 0, 80, "OK", "CLIENT", "{\"ai.span.kind\":\"MCP\"}");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper())
                .read(WINDOW, List.of("visible"), Map.of());

        assertThat(observations.get("external")).isEqualTo(Map.of("calls", List.of(
                        new InsightActivity.Invocation("visible", "MCP", "customerLookup", 1, 1, 0, 1, 10L, 1),
                        new InsightActivity.Invocation("visible", "TOOL", "dify-node-tool", 1, 0, 1, 1, 30L, 1),
                        new InsightActivity.Invocation("visible", "TOOL", "findBalance", 1, 1, 0, 1, 50L, 1),
                        new InsightActivity.Invocation("visible", "SKILL", "mortgageGuide", 1, 1, 0, 1, 20L, 1),
                        new InsightActivity.Invocation("visible", "RAG", "searchProducts", 1, 1, 0, 1, 40L, 1)),
                "failureTraces", List.of(new InsightActivity.FailedInvocation(
                        "visible", "TOOL", "dify-node-tool", List.of("0".repeat(31) + "c")))));
    }

    @Test
    void readsMixedCaseInvocationValuesFromPersistedSemanticAttributes() {
        insertSpan("visible", "a", "productLookup", 100, 10, "OK", "INTERNAL",
                "{\"gen_ai.span.kind\":\"ReTrIeVeR\"}");
        insertSpan("visible", "b", "balanceLookup", 99, 20, "OK", "INTERNAL",
                "{\"gen_ai.span.type\":\"ExEcUtE_ToOl\"}");
        insertSpan("visible", "c", "mortgageLookup", 98, 30, "ERROR", "INTERNAL",
                "{\n  \"gen_ai.operation.name\"\t:\n  \"ReTrIeVeR\"\n}");
        insertSpan("visible", "d", "customerLookup", 97, 40, "OK", "CLIENT",
                "{ \"ai.span.kind\"\t:\n\"mCp\" }");
        insertSpan("visible", "e", "unrelatedValue", 96, 50, "OK", "INTERNAL",
                "{\"message\":\"execute_tool\"}");
        insertSpan("visible", "f", "unrelatedKey", 95, 60, "OK", "INTERNAL",
                "{\"GEN_AI.SPAN.KIND\":\"tool\"}");
        insertSpan("private", "1", "privateLookup", 94, 70, "OK", "CLIENT",
                "{\"gen_ai.span.kind\":\"ReTrIeVeR\"}");
        insertSpan("visible", "2", "afterClose", 0, 80, "OK", "CLIENT",
                "{\"gen_ai.span.kind\":\"ReTrIeVeR\"}");
        spans.flush();

        assertThat(spans.insightInvocationCandidates(List.of("visible"), WINDOW.from(), WINDOW.to(), PageRequest.of(0, 20)))
                .extracting(SpanEntity::getOperationName)
                .containsExactly("customerLookup", "mortgageLookup", "balanceLookup", "productLookup");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper())
                .read(WINDOW, List.of("visible"), Map.of());
        assertThat(observations.get("external")).isEqualTo(Map.of("calls", List.of(
                        new InsightActivity.Invocation("visible", "TOOL", "balanceLookup", 1, 1, 0, 1, 20L, 1),
                        new InsightActivity.Invocation("visible", "MCP", "customerLookup", 1, 1, 0, 1, 40L, 1),
                        new InsightActivity.Invocation("visible", "RAG", "mortgageLookup", 1, 0, 1, 1, 30L, 1),
                        new InsightActivity.Invocation("visible", "RAG", "productLookup", 1, 1, 0, 1, 10L, 1)),
                "failureTraces", List.of(new InsightActivity.FailedInvocation(
                        "visible", "RAG", "mortgageLookup", List.of("0".repeat(31) + "c")))));
    }

    @Test
    void attributesIncompleteRepliesToTheLastInWindowTurnEvenAfterTheSessionChanges() {
        insertSession("visible", "a", "answered", 100, -10);
        insertSession("visible", "a", "clarifying", 90, -20);
        insertSession("private", "a", "clarifying", 90, 5);
        insertTurn("visible", "a", "answered", 50, "completed", "BALANCE", "answer");
        insertTurn("visible", "a", "answered", -10, "waiting_user", "TRANSFER", "clarify later");
        insertTurn("visible", "a", "clarifying", 60, "failed", "BALANCE", null);
        insertTurn("visible", "a", "clarifying", 40, "waiting_user", "TRANSFER", "clarify");
        insertTurn("visible", "a", "clarifying", 0, "completed", "WEALTH", "after close");
        insertTurn("private", "a", "clarifying", 40, "completed", "TRANSFER", "private");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper())
                .read(WINDOW, List.of("visible"), Map.of());
        var funnel = (Map<?, ?>) observations.get("funnel");
        assertThat(funnel.get("cohort")).isEqualTo(List.of(new InsightActivity.Cohort("visible", 2, 2, 2, 1)));
        assertThat(funnel.get("incompleteReplies")).isEqualTo(new InsightActivity.IncompleteReplies(2, 1,
                List.of(new InsightActivity.ProfileBucket("TRANSFER", 1)),
                List.of(new InsightActivity.ProfileBucket("WAITING_USER", 1)),
                List.of(new InsightActivity.ProfileBucket("2", 1))));
    }

    @Test
    void projectsScopedTrafficRoutesAndDurationsWithoutResponseContent() {
        insertVisit("visible", "one", "unique", 20);
        insertVisit("visible", "two", "unique", 19);
        insertVisit("private", "other", "unique", 20);
        insertVisit("visible", "late", "another", 0);
        insertSession("visible", "a", "short", 10, 8);
        insertSession("visible", "a", "slow", 10, 1);
        insertSession("private", "a", "hidden", 20, 1);
        turns.save(SessionTurn.builder().systemKey("visible").producer("a").sessionId("short")
                .turnId("next").turnNumber(1).timestamp(CLOSE.minusSeconds(5))
                .intent("WEALTH_INTERPRET").confidence(0.8).build());
        turns.save(SessionTurn.builder().systemKey("visible").producer("a").sessionId("slow")
                .turnId("next").turnNumber(1).timestamp(CLOSE.minusSeconds(4))
                .intent("WEALTH_INTERPRET").confidence(8.0).build());
        var observations = new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of());
        assertThat(((Map<?, ?>) observations.get("funnel")).get("traffic")).isEqualTo(List.of(
                new InsightActivity.PageTraffic("visible", "wealth", 2, 1L)));
        assertThat(((Map<?, ?>) observations.get("accuracy")).get("routes")).isEqualTo(List.of(
                new InsightActivity.IntentActivity("visible", "WEALTH_INTERPRET", 2, 1, 0.8)));
        assertThat(((Map<?, ?>) observations.get("diagnosis")).get("sessionLatency")).isEqualTo(
                new InsightActivity.SessionLatency(2, 9000L, List.of(new InsightActivity.SlowSession(
                        "visible", "a", "slow", CLOSE.minusSeconds(10).toString(), 9000L, null))));
    }

    @Test
    void groupsRoutedTurnsOnlyUnderOneObservedExecutionAgentInTheSameSystem() {
        insertRouteTurn("assigned-a", "trace-a", 5, 0.0);
        insertRouteTurn("assigned-b", "trace-b", 5, 0.8);
        insertRouteTurn("ambiguous", "trace-ambiguous", 4, null);
        insertRouteTurn("shared-first", "trace-shared", 3, null);
        insertRouteTurn("shared-later", "trace-shared", 0, null);
        insertRouteTurn("no-local-agent", "trace-private", 2, 2.0);
        insertRouteSpan("visible", "trace-a", "a1", "L2", "AdviceAgent");
        insertRouteSpan("visible", "trace-a", "a2", "L2", "AdviceAgent");
        insertRouteSpan("visible", "trace-a", "a3", "L1", "Router");
        insertRouteSpan("visible", "trace-b", "b1", "L2", "TransferAgent");
        insertRouteSpan("visible", "trace-ambiguous", "m1", "L2", "AdviceAgent");
        insertRouteSpan("visible", "trace-ambiguous", "m2", "L2", "TransferAgent");
        insertRouteSpan("visible", "trace-shared", "s1", "L2", "AdviceAgent");
        insertRouteSpan("private", "trace-private", "p1", "L2", "PrivateAgent");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of());
        var accuracy = (Map<?, ?>) observations.get("accuracy");
        assertThat(accuracy.get("routes")).isEqualTo(List.of(
                new InsightActivity.IntentActivity("visible", "WEALTH_INTERPRET", 5, 2, 0.4)));
        assertThat((List<?>) accuracy.get("agentRoutes")).hasSize(3);
        assertThat(accuracy.get("agentRoutes")).isEqualTo(List.of(
                new InsightActivity.AgentIntentActivity("visible", "WEALTH_INTERPRET", "AdviceAgent", 1, 1, 0.0),
                new InsightActivity.AgentIntentActivity("visible", "WEALTH_INTERPRET", "TransferAgent", 1, 1, 0.8),
                new InsightActivity.AgentIntentActivity("visible", "WEALTH_INTERPRET", null, 3, 0, null)));
    }

    private void insertRouteTurn(String id, String trace, long offset, Double confidence) {
        turns.save(SessionTurn.builder().systemKey("visible").producer("producer").sessionId(id)
                .turnId(id).turnNumber(1).traceId(trace).timestamp(CLOSE.minusSeconds(offset))
                .intent("WEALTH_INTERPRET").confidence(confidence).build());
    }

    private void insertRouteSpan(String system, String trace, String id, String layer, String name) {
        var span = new SpanEntity();
        span.setSystemKey(system);
        span.setTraceId(trace);
        span.setSpanId(id);
        span.setOperationName(name);
        span.setStartTime(CLOSE.minusSeconds(10));
        span.setAttributes("{\"agent.layer\":\"%s\",\"agent.name\":\"%s\"}".formatted(layer, name));
        spans.save(span);
    }

    @Test
    void countsOnlyValidatedDemoReceiptsOncePerAttemptWithinScopeAndWindow() {
        String receipt = """
                {"business_result_state":"AVAILABLE","business_result":{"schema_version":"1","scope":"DEMO",
                 "summary":"COMPLETED","operations":[{"operation_id":"operation","tool_call_id":"call","attempt":1,
                 "tool_name":"query_balance","outcome":"COMPLETED","result_code":"COMPLETED","code_source":"TOOL_STATUS",
                 "receipt_kind":"DEMO_QUERY_RESULT","receipt":{"currency":"CNY","balance":42}}]}}
                """;
        insertReceipt("visible", "a", 1, 30, receipt);
        insertReceipt("visible", "a", 2, 29, receipt);
        insertReceipt("visible", "b", 1, 28, receipt);
        insertReceipt("private", "c", 1, 27, receipt);
        insertReceipt("visible", "d", 1, 0, receipt);
        insertReceipt("visible", "e", 1, 26, receipt.replace("\"DEMO\"", "\"LIVE\""));
        insertReceipt("visible", "f", 1, 25, receipt.replace("\"balance\":42", "\"unexpected\":42"));

        var observations = new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of());
        assertThat(((Map<?, ?>) observations.get("funnel")).get("demoReceipts"))
                .isEqualTo(List.of(new InsightActivity.ProfileBucket("DEMO_QUERY_RESULT", 2)));
    }

    @Test
    void countsTrustedPurchaseRoundsAndIgnoresOrphansAndPrivateSystems() {
        // Round "turn-full": 曝光 + 两次点击 + 发起 + 成交 => 该轮 1/1/1。
        insertPurchaseEvent("visible", "a", "turn-full", "exp-full", "mbank_result_card_impression", 80, "bound", "flow");
        insertPurchaseEvent("visible", "a", "turn-full", "exp-full", "mbank_result_card_click", 75, "bound", "flow");
        insertPurchaseEvent("visible", "a", "turn-full", "exp-full", "mbank_result_card_click", 74, "bound", "flow");
        insertPurchaseEvent("visible", "a", "turn-full", "exp-full", "mbank_business_flow_started", 70, "bound", "flow");
        insertPurchaseEvent("visible", "a", "turn-full", "exp-full", "mbank_business_flow_completed", 60, "bound", "flow");
        // Round "turn-partial": 只有曝光，没有交互 => 只贡献 1 次曝光。
        insertPurchaseEvent("visible", "a", "turn-partial", "exp-partial", "mbank_result_card_impression", 80, "bound", "flow-2");
        // 孤儿点击：该轮没有产品曝光 => 绝不计入。
        insertPurchaseEvent("visible", "a", "turn-orphan", "exp-orphan", "mbank_result_card_click", 70, "bound", "flow-3");
        // 越权系统的事件不计入。
        insertPurchaseEvent("private", "b", "turn-private", "exp-private", "mbank_result_card_impression", 80, "bound", "flow");

        var observations = new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of());
        assertThat(((Map<?, ?>) observations.get("funnel")).get("wealthPurchase"))
                .isEqualTo(new InsightPurchaseFunnel.Counts(2, 1, 1));
    }

    @Test
    void countsAdmittedBrowserProductFunnelAndDeduplicatesDualEmissionByRound() {
        // 纯浏览器一轮完整产品购买（卡片与流程事件共用同一 turnId）。
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-brw", "t-brw", "sr-1", "card-1", "exp-1",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 90);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-brw", "t-brw", "sr-1", "card-1", "exp-1",
                "mbank_result_card_click", "WEALTH_PRODUCT", "primary_action", null, null, null, 80);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-brw", "t-brw", "sr-1", "card-1", null,
                "mbank_business_flow_started", null, null, "flow-brw", "WEALTH_PURCHASE", null, 70);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-brw", "t-brw", "sr-1", "card-1", null,
                "mbank_business_flow_completed", null, null, "flow-brw", "WEALTH_PURCHASE", "SUCCESS", 60);

        // 噪声：解读点击 / 转账流程 / 越权系统 / 窗口外 —— 只有那条产品曝光算 1 次曝光。
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-sec", "t-sec", "sr-2", "card-2", "exp-2",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 85);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-sec", "t-sec", "sr-2", "card-2", "exp-2",
                "mbank_result_card_click", "WEALTH_PRODUCT", "open", null, null, null, 75);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-sec", "t-sec", "sr-2", "card-2", null,
                "mbank_business_flow_started", null, null, "flow-xfer", "TRANSFER", null, 65);
        insertBrowserPurchaseEvent("private", "browser-p", "sess-priv", "t-priv", "sr-p", "card-p", "exp-p",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 85);
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-late", "t-late", "sr-l", "card-l", "exp-l",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 0);

        // 同一轮双通道（bound + 浏览器）各自上报：按轮次去重只算 1 轮。
        insertPurchaseEvent("visible", "dual-p", "t-dual", "exp-dual", "mbank_result_card_impression", 95, "bound", "flow-dual");
        insertPurchaseEvent("visible", "dual-p", "t-dual", "exp-dual", "mbank_result_card_click", 85, "bound", "flow-dual");
        insertPurchaseEvent("visible", "dual-p", "t-dual", "exp-dual", "mbank_business_flow_started", 75, "bound", "flow-dual");
        insertPurchaseEvent("visible", "dual-p", "t-dual", "exp-dual", "mbank_business_flow_completed", 65, "bound", "flow-dual");
        insertBrowserPurchaseEvent("visible", "dual-p", "session", "t-dual", "search", "card", "exp-dual",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 94);
        insertBrowserPurchaseEvent("visible", "dual-p", "session", "t-dual", "search", "card", "exp-dual",
                "mbank_result_card_click", "WEALTH_PRODUCT", "primary_action", null, null, null, 84);
        insertBrowserPurchaseEvent("visible", "dual-p", "session", "t-dual", "search", "card", null,
                "mbank_business_flow_started", null, null, "flow-dual-brw", "WEALTH_PURCHASE", null, 74);
        insertBrowserPurchaseEvent("visible", "dual-p", "session", "t-dual", "search", "card", null,
                "mbank_business_flow_completed", null, null, "flow-dual-brw", "WEALTH_PURCHASE", "ACCEPTED", 64);

        var fetched = events.insightPurchaseEvents(List.of("visible"), WINDOW.from(), WINDOW.to(), PageRequest.of(0, 100));
        assertThat(fetched).extracting(BusinessEvent::getEventType)
                .contains("mbank_business_flow_started", "mbank_business_flow_completed");
        assertThat(fetched).noneMatch(e -> "TRANSFER".equals(e.getBusinessType()));
        assertThat(fetched).noneMatch(e -> "private".equals(e.getSystemKey()));

        var observations = new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of());
        // 轮次：t-brw（完整）+ t-sec（仅曝光）+ t-dual（双通道合并）= 3 曝光；点击/成功：2。
        assertThat(((Map<?, ?>) observations.get("funnel")).get("wealthPurchase"))
                .isEqualTo(new InsightPurchaseFunnel.Counts(3, 2, 2));
    }

    @Test
    void pointsFromAnEmptyShortWindowToProductExposureInTheTrailingDay() {
        // 一小时前有一次产品曝光：它不在 30 分钟窗内，但读者需要知道"不是从没推荐过"。
        insertBrowserPurchaseEvent("visible", "browser-p", "sess-old", "t-old", "sr-o", "card-o", "exp-o",
                "mbank_result_card_impression", "WEALTH_PRODUCT", null, null, null, null, 3600);

        var shortFunnel = (Map<?, ?>) new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(WINDOW, List.of("visible"), Map.of()).get("funnel");
        assertThat(shortFunnel.get("wealthPurchase")).isEqualTo(new InsightPurchaseFunnel.Counts(0, 0, 0));
        assertThat(shortFunnel.get("wealthPurchaseNearby")).isEqualTo(Map.of(
                "hours", 24, "impressions", 1L, "clicks", 0L, "succeeded", 0L,
                "lastImpressionAt", CLOSE.minusSeconds(3600).toString()));

        // 窗口本身已覆盖 24 小时并读到了曝光：没有更宽的窗口可指，也不附加多余键。
        var dayFunnel = (Map<?, ?>) new InsightActivity(sessions, spans, new ObjectMapper(), events, turns, facts)
                .read(InsightWindow.of("24h", CLOSE), List.of("visible"), Map.of()).get("funnel");
        assertThat(dayFunnel.get("wealthPurchase")).isEqualTo(new InsightPurchaseFunnel.Counts(1, 0, 0));
        assertThat(dayFunnel.containsKey("wealthPurchaseNearby")).isFalse();
    }

    private void insertBrowserPurchaseEvent(String system, String producer, String session, String turn,
                                            String search, String card,
                                            String exposure, String eventType, String cardType, String actionType,
                                            String flowId, String businessType, String result, long offset) {
        var event = new BusinessEvent();
        event.setEventId(String.join("-", system, producer, session, eventType, Long.toString(offset)));
        event.setSystemKey(system);
        event.setProducer(producer);
        event.setSessionId(session);
        event.setTurnId(turn);
        event.setSearchId(search);
        event.setCardId(card);
        event.setExposureId(exposure);
        event.setCardType(cardType);
        event.setSource("admitted-browser-event");
        event.setEventType(eventType);
        event.setActionType(actionType);
        event.setFlowId(flowId);
        event.setBusinessType(businessType);
        event.setResult(result);
        event.setCreatedAt(CLOSE.minusSeconds(offset));
        events.save(event);
    }

    private void insertPurchaseEvent(String system, String producer, String turn, String exposure, String eventType,
                                     long offset, String source, String flow) {
        var event = new BusinessEvent();
        event.setEventId(String.join("-", system, producer, turn, exposure, eventType, Long.toString(offset)));
        event.setSystemKey(system);
        event.setProducer(producer);
        event.setSessionId("session");
        event.setTurnId(turn);
        event.setSearchId("search");
        event.setCardId("card");
        event.setExposureId(exposure);
        event.setFlowId(flow);
        event.setProductCode("HTF-WJ");
        event.setCardType("WEALTH_PRODUCT");
        event.setSource(source);
        event.setEventType(eventType);
        event.setBusinessType("fund_purchase");
        event.setActionType("primary_action");
        event.setCreatedAt(CLOSE.minusSeconds(offset));
        if (eventType.equals("mbank_business_flow_completed")) {
            event.setPurchaseOrderKey("order-" + exposure);
            event.setResult("ACCEPTED");
        }
        events.save(event);
    }

    private void insertReceipt(String system, String producer, long sequence, long secondsBeforeClose, String projection) {
        var request = new SessionEventIngestRequest("1.1", "event-" + sequence, "TURN_COMPLETED",
                CLOSE.minusSeconds(secondsBeforeClose), producer, "session", "turn", sequence,
                null, null, null, null, "completed", null, Map.of());
        var fact = new SessionFactEvent(request, projection, CLOSE);
        fact.assignSystemKey(system);
        facts.save(fact);
    }

    private void insertVisit(String system, String id, String user, long offset) {
        BusinessEvent event = new BusinessEvent();
        event.setSystemKey(system);
        event.setProducer("producer");
        event.setEventId(id);
        event.setUserId(user);
        event.setEventType("mbank_page_view");
        event.setPage("wealth");
        event.setCreatedAt(CLOSE.minusSeconds(offset));
        events.save(event);
    }

    private void insertSession(String system, String producer, String id, long start, long end) {
        sessions.save(Session.builder().systemKey(system).producer(producer).sessionId(id)
                .startTime(CLOSE.minusSeconds(start)).endTime(CLOSE.minusSeconds(end))
                .durationMs((start - end) * 1000).status("completed").build());
    }

    private void insertTurn(String system, String producer, String id, long time, String response) {
        insertTurn(system, producer, id, time, "completed", null, response);
    }

    private void insertTurn(String system, String producer, String id, long time, String status, String intent,
                            String response) {
        turns.save(SessionTurn.builder().systemKey(system).producer(producer).sessionId(id).turnId("turn-" + time)
                .turnNumber(1).timestamp(CLOSE.minusSeconds(time)).status(status).intent(intent)
                .aiResponse(response).build());
    }

    private void insertSpan(String system, String id, String op, long time, long duration, String status) {
        insertSpan(system, id, op, time, duration, status, null, null);
    }

    private void insertSpan(String system, String id, String op, long time, long duration, String status,
                            String kind, String attributes) {
        SpanEntity span = new SpanEntity();
        span.setSystemKey(system);
        span.setTraceId("0".repeat(31) + id);
        span.setSpanId("span-" + id);
        span.setOperationName(op);
        span.setStartTime(CLOSE.minusSeconds(time));
        span.setDurationMs(duration);
        span.setStatusCode(status);
        span.setKind(kind);
        span.setAttributes(attributes);
        spans.save(span);
    }
}
