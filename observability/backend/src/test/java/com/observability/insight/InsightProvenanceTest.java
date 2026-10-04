package com.observability.insight;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SessionRepository;
import com.observability.repository.SessionTurnRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.AIInsightsService;
import com.observability.service.InsightsEngineService;
import com.observability.service.MetricsQueryService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InsightProvenanceTest {

    /** B1-R03：证据查询显式携带授权范围（mock 的 metrics 不区分 grantedSystemKeys）。 */
    private static final InsightScopeContext SCOPE =
            InsightScopeContext.of(List.of("L0-DomainRouter"), "authv-prov");

    @Test
    @SuppressWarnings("unchecked")
    void everyMetricInsightContainsEvidenceAndOnlyAvailableSourcesBecomeNumericFacts() {
        MetricsQueryService metrics = mock(MetricsQueryService.class);
        when(metrics.queryGoverned(any(MetricQuery.class))).thenAnswer(invocation -> {
            MetricQuery query = invocation.getArgument(0);
            Instant at = query.to();
            return new MetricQueryResult(
                    query.metricId(), query.canonicalName(), query.window(),
                    List.of(new MetricPoint(at, 900.0, 25.0, 22_500.0,
                            600.0, 1_250.0, 1_800.0, Map.of())),
                    MetricDataStatus.FRESH, at, 0, "sql-fallback");
        });
        InsightEvidenceService evidence = new InsightEvidenceService(
                new BackendMetricCatalog(), metrics);
        InsightsEngineService engine = engine(metrics);
        engine.configureInsightEvidence(evidence);

        List<Map<String, Object>> cards = engine.analyzePerformance(SCOPE);

        assertThat(cards).hasSize(3);
        for (Map<String, Object> card : cards) {
            assertThat(card).containsKeys(
                    "insightId", "window", "scope", "evidence",
                    "conclusion", "impact", "recommendedAction",
                    "generatorVersion", "generatedAt");
            Map<String, Object> evidenceMap = (Map<String, Object>) card.get("evidence");
            assertThat(evidenceMap).containsKeys(
                    "metricIds", "sampleSize", "windowStart", "windowEnd",
                    "sourceStatus", "source");
        }

        Map<String, Object> latency = cards.get(0);
        assertThat(latency.get("metricId")).isEqualTo("RUN-001");
        assertThat(latency.get("value")).isEqualTo(1_250.0);
        assertThat(((Map<String, Object>) latency.get("evidence")).get("sourceStatus"))
                .isEqualTo("FRESH");

        Map<String, Object> intentAccuracy = cards.get(1);
        assertThat(intentAccuracy.get("metricId")).isEqualTo("QLT-025");
        assertThat(intentAccuracy.get("value")).isNull();
        assertThat(((Map<String, Object>) intentAccuracy.get("evidence")).get("sourceStatus"))
                .isEqualTo("WAITING_EXTERNAL");
        assertThat(intentAccuracy.get("conclusion").toString()).contains("待外部评测");

        Map<String, Object> businessCompletion = cards.get(2);
        assertThat(businessCompletion.get("metricId")).isEqualTo("BUS-020");
        assertThat(businessCompletion.get("value")).isNull();
        assertThat(((Map<String, Object>) businessCompletion.get("evidence")).get("sourceStatus"))
                .isEqualTo("WAITING_EXTERNAL");

        ArgumentCaptor<MetricQuery> query = ArgumentCaptor.forClass(MetricQuery.class);
        verify(metrics).queryGoverned(query.capture());
        assertThat(query.getValue().metricId()).isEqualTo("RUN-001");
    }

    @Test
    void waitingExternalMetricDoesNotQueryTheRealtimeMetricPlane() {
        MetricsQueryService metrics = mock(MetricsQueryService.class);
        InsightEvidenceService evidence = new InsightEvidenceService(
                new BackendMetricCatalog(), metrics);

        InsightMetricValue value = evidence.query(
                "QLT-025", Instant.parse("2026-08-25T00:00:00Z"),
                Instant.parse("2026-08-25T06:00:00Z"), "5m",
                InsightEvidenceService.Statistic.LAST_VALUE);

        assertThat(value.value()).isNull();
        assertThat(value.evidence().sourceStatus()).isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
        verifyNoInteractions(metrics);
    }

    private InsightsEngineService engine(MetricsQueryService metrics) {
        return new InsightsEngineService(
                mock(MetricsAggRepository.class), mock(SpanRepository.class),
                mock(SessionRepository.class), mock(SessionTurnRepository.class),
                mock(AIInsightsService.class), mock(RedisMetricsService.class), metrics);
    }
}
