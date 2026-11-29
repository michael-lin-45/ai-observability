package com.observability.insight;

import com.observability.dto.SlowSessionBlock;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.model.Session;
import com.observability.model.SessionTurn;
import com.observability.model.SpanEntity;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.security.SystemQueryScope;
import com.observability.service.AIInsightsService;
import com.observability.service.InsightsEngineService;
import com.observability.service.MetricsQueryService;
import com.observability.service.RedisMetricsService;
import com.observability.service.SatisfactionService;
import com.observability.service.ToolStatsService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FrameworkAgnosticInsightsAuditTest {

    private static final Instant NOW = Instant.parse("2026-10-03T06:13:00Z");

    private static SpanEntity span(
            String systemKey,
            String traceId,
            String spanId,
            String operationName,
            String kind,
            String statusCode,
            Long durationMs,
            String attributes) {
        SpanEntity entity = new SpanEntity();
        entity.setSystemKey(systemKey);
        entity.setTraceId(traceId);
        entity.setSpanId(spanId);
        entity.setOperationName(operationName);
        entity.setKind(kind);
        entity.setStatusCode(statusCode);
        entity.setDurationMs(durationMs);
        entity.setAttributes(attributes);
        return entity;
    }

    @Test
    void slowSessionSummariesClassifyRootCauseAndMainAgentFrameworkAgnostically() throws Exception {
        SessionRepository sessionRepo = mock(SessionRepository.class);
        SessionTurnRepository turnRepo = mock(SessionTurnRepository.class);
        SpanRepository spanRepo = mock(SpanRepository.class);

        Session sLlm = Session.builder()
                .systemKey("mobile-bank-jiuwen-java")
                .producer("jiuwen-agent")
                .sessionId("sess-jw-slow")
                .durationSeconds(9L)
                .turnCount(2)
                .intentFlow("转账汇款 -> 额度校验")
                .build();
        Session sTool = Session.builder()
                .systemKey("langchain-assistant")
                .producer("langchain")
                .sessionId("sess-lc-slow")
                .durationSeconds(6L)
                .turnCount(2)
                .intentFlow("资产查询")
                .build();
        when(sessionRepo.findScopedByTimeRange(anyList(), any(), any())).thenReturn(List.of(sLlm, sTool));
        when(turnRepo.findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(eq("sess-jw-slow"), anyList()))
                .thenReturn(List.of(SessionTurn.builder().traceId("tr-jw").turnNumber(1).build()));
        when(turnRepo.findBySessionIdAndSystemKeyInOrderByTurnNumberAsc(eq("sess-lc-slow"), anyList()))
                .thenReturn(List.of(SessionTurn.builder().traceId("tr-lc").turnNumber(1).build()));
        when(spanRepo.findByTraceIdInAndSystemKeyIn(eq(List.of("tr-jw")), anyList()))
                .thenReturn(List.of(span("mobile-bank-jiuwen-java", "tr-jw", "sp-1",
                        "llm.chat", "CLIENT", "OK", 4200L, "{\"ai.agent.name\":\"TransferAgent\"}")));
        when(spanRepo.findByTraceIdInAndSystemKeyIn(eq(List.of("tr-lc")), anyList()))
                .thenReturn(List.of(span("langchain-assistant", "tr-lc", "sp-2",
                        "tool:balance_query", "TOOL", "OK", 3100L, "{\"agent.name\":\"PortfolioAgent\"}")));

        InsightsEngineService engine = new InsightsEngineService(
                mock(MetricsAggRepository.class), spanRepo, sessionRepo, turnRepo,
                mock(AIInsightsService.class), mock(RedisMetricsService.class), mock(MetricsQueryService.class));

        Method m = InsightsEngineService.class.getDeclaredMethod("slowSessionSummaries", InsightScopeContext.class);
        m.setAccessible(true);
        SlowSessionBlock block = (SlowSessionBlock) m.invoke(
                engine, InsightScopeContext.of(List.of("mobile-bank-jiuwen-java", "langchain-assistant"), "authv"));

        assertThat(block.isTriggered()).isTrue();
        assertThat(block.getRows()).hasSize(2);
        assertThat(block.getRows().get(0).getSystemKey()).isEqualTo("mobile-bank-jiuwen-java");
        assertThat(block.getRows().get(0).getRootCauseCategory()).isEqualTo("LLM 调用慢");
        assertThat(block.getRows().get(0).getMainAgent()).isEqualTo("TransferAgent");
        assertThat(block.getRows().get(1).getSystemKey()).isEqualTo("langchain-assistant");
        assertThat(block.getRows().get(1).getRootCauseCategory()).isEqualTo("工具调用慢");
        assertThat(block.getRows().get(1).getMainAgent()).isEqualTo("PortfolioAgent");
    }

    @Test
    void satisfactionOverviewPopulatesDomainAndDurationAndSubmitsWithoutDemoHardcode() {
        SessionRepository sessionRepo = mock(SessionRepository.class);
        SessionTurnRepository turnRepo = mock(SessionTurnRepository.class);
        SystemQueryScope scope = mock(SystemQueryScope.class);
        when(scope.readableSystemKeys()).thenReturn(List.of("mobile-bank-jiuwen-java"));

        Session s = Session.builder()
                .systemKey("mobile-bank-jiuwen-java")
                .producer("jiuwen-prod")
                .sessionId("sess-jw-unsat")
                .userId("u-1")
                .durationSeconds(125L)
                .intentFlow("信用卡分期 -> 费率试算")
                .build();
        s.setSatisfactionRating("unsatisfied");
        s.setSatisfactionReason("回复太慢");

        when(sessionRepo.findScopedByTimeRange(eq(List.of("mobile-bank-jiuwen-java")), any(), any()))
                .thenReturn(List.of(s));
        when(sessionRepo.findBySessionIdIn(List.of("sess-jw-unsat"))).thenReturn(List.of(s));
        when(turnRepo.findBySystemKeyAndProducerAndSessionIdOrderByTurnNumberAsc(
                "mobile-bank-jiuwen-java", "jiuwen-prod", "sess-jw-unsat"))
                .thenReturn(List.of(SessionTurn.builder().userMessage("分期费率是多少").build()));

        SatisfactionService service = new SatisfactionService(sessionRepo, turnRepo);
        Map<String, Object> overview = service.getSatisfaction(null, null, scope);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lowScore = (List<Map<String, Object>>) overview.get("lowScoreSessions");
        assertThat(lowScore).hasSize(1);
        assertThat(lowScore.get(0)).containsEntry("domain", "信用卡分期");
        assertThat(lowScore.get(0)).containsEntry("durationSeconds", 125L);
        assertThat(lowScore.get(0)).containsEntry("duration", "2m 5s");
        assertThat(lowScore.get(0)).containsEntry("systemKey", "mobile-bank-jiuwen-java");

        service.submitSatisfaction("sess-jw-unsat", "neutral", "补充说明");
        verify(sessionRepo).save(s);
        assertThat(s.getSatisfactionRating()).isEqualTo("neutral");
    }

    @Test
    void insightSnapshotPreservesCoverageAndExpandsSliceMetricsAcrossAgentsAndModels() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService metrics = mock(MetricsQueryService.class);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> results = new LinkedHashMap<>();
            queries.forEach((id, query) -> {
                if ("RUN-001".equals(id)) {
                    results.put(id, new MetricQueryResult(
                            id, query.canonicalName(), query.window(),
                            List.of(
                                    new MetricPoint(NOW.minusSeconds(20), 1200.0, 40.0, null, null, 1200.0, null,
                                            Map.of("agent_id", "RouterAgent", "system_key", "mobile-bank-jiuwen-java")),
                                    new MetricPoint(NOW.minusSeconds(10), 4500.0, 25.0, null, null, 4500.0, null,
                                            Map.of("agent_id", "TransferAgent", "system_key", "mobile-bank-jiuwen-java"))),
                            MetricDataStatus.FRESH, NOW, 10, "prometheus"));
                } else {
                    results.put(id, new MetricQueryResult(
                            id, query.canonicalName(), query.window(),
                            List.of(new MetricPoint(NOW, 100.0, 20.0, null, null, 100.0, null, Map.of())),
                            MetricDataStatus.FRESH, NOW, 10, "prometheus"));
                }
            });
            return results;
        });

        InsightSnapshotService snapshotService = new InsightSnapshotService(
                catalog, metrics, new InsightRuleRegistry(), Clock.fixed(NOW, ZoneOffset.UTC));
        InsightScopeContext scope = InsightScopeContext.of(List.of("mobile-bank-jiuwen-java"), "authv-1");
        Map<String, Object> perfTab = snapshotService.tab("1h", "perf", scope);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> collapsed = (List<Map<String, Object>>) perfTab.get("metrics");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> expanded = (List<Map<String, Object>>) perfTab.get("sliceMetrics");

        long run001Collapsed = collapsed.stream().filter(r -> "RUN-001".equals(r.get("metricId"))).count();
        long run001Expanded = expanded.stream().filter(r -> "RUN-001".equals(r.get("metricId"))).count();
        assertThat(run001Collapsed).isEqualTo(1);
        assertThat(run001Expanded).isEqualTo(2);
    }

    @Test
    void toolStatsExtractsAiToolNameAndComputesFloatingErrorRate() {
        SpanRepository spanRepo = mock(SpanRepository.class);
        SystemQueryScope scope = mock(SystemQueryScope.class);
        when(scope.readableSystemKeys()).thenReturn(List.of("mobile-bank-jiuwen-java"));
        when(spanRepo.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(anyList(), any(), any()))
                .thenReturn(List.of(
                        span("mobile-bank-jiuwen-java", "tr-1", "s-1", "call_crm", "INTERNAL", "OK", 10L,
                                "{\"ai.tool.name\":\"crm_lookup\"}"),
                        span("mobile-bank-jiuwen-java", "tr-2", "s-2", "call_crm", "INTERNAL", "OK", 10L,
                                "{\"ai.tool.name\":\"crm_lookup\"}"),
                        span("mobile-bank-jiuwen-java", "tr-3", "s-3", "call_crm", "INTERNAL", "ERROR", 10L,
                                "{\"ai.tool.name\":\"crm_lookup\"}")));

        ToolStatsService toolStats = new ToolStatsService(mock(MetricsAggRepository.class));
        ReflectionTestUtils.setField(toolStats, "spans", spanRepo);

        Map<String, Object> result = toolStats.getToolStats(null, null, scope);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> details = (List<Map<String, Object>>) result.get("details");
        assertThat(details).hasSize(1);
        assertThat(details.get(0)).containsEntry("tool", "mobile-bank-jiuwen-java/crm_lookup");
        assertThat(details.get(0)).containsEntry("errorRate", 33.3);
    }
}
