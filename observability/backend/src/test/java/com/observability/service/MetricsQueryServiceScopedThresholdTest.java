package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.DerivedMetricEvaluator;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.metrics.MetricThresholdStatus;
import com.observability.metrics.SettledTurnCohortQuery;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetricsQueryServiceScopedThresholdTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();
    private final Instant to = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private final Instant from = to.minusSeconds(3600);

    private MetricsQueryService serviceWithTurns(List<SettledTurnCohortQuery.ClosedTurn> turns) {
        MetricsQueryService service = new MetricsQueryService(
                null, null, null, null, new ObjectMapper(), null, null,
                catalog, new DerivedMetricEvaluator(), new MetricThresholdEvaluator());
        service.configureGovernedMetricPorts(
                q -> MetricQueryResult.noData(q, "prom"),
                q -> MetricQueryResult.noData(q, "sql"),
                "sql");
        SettledTurnCohortQuery cohort = new SettledTurnCohortQuery((systems, f, t) ->
                turns.stream().filter(turn -> systems.contains(turn.system())).toList());
        ReflectionTestUtils.setField(service, "settledTurnCohortQuery", cohort);
        return service;
    }

    private List<SettledTurnCohortQuery.ClosedTurn> makeTurns(
            String system, String producer, Instant at, int successCount, int failureCount) {
        List<SettledTurnCohortQuery.ClosedTurn> list = new ArrayList<>();
        for (int i = 0; i < successCount; i++) {
            list.add(new SettledTurnCohortQuery.ClosedTurn(system, producer, at, "SUCCESS", "ENTERED", at));
        }
        for (int i = 0; i < failureCount; i++) {
            list.add(new SettledTurnCohortQuery.ClosedTurn(system, producer, at, "FAILURE", "ENTERED", at));
        }
        return list;
    }

    @Test
    void allSystemsDoNotEvaluateDecisionLockedRatioWhileEachSystemKeepsItsThreshold() {
        Instant bucket1 = to.minusSeconds(600);
        Instant bucket2 = to.minusSeconds(120);
        List<SettledTurnCohortQuery.ClosedTurn> turns = new ArrayList<>();
        // sys-a: 100% healthy (20/20)
        turns.addAll(makeTurns("sys-a", "prod-a", bucket1, 10, 0));
        turns.addAll(makeTurns("sys-a", "prod-a", bucket2, 10, 0));
        // sys-b: degraded (16/20 = 80%). Topic 87 requires AGT-002 to stay split across systems.
        turns.addAll(makeTurns("sys-b", "prod-b", bucket1, 8, 2));
        turns.addAll(makeTurns("sys-b", "prod-b", bucket2, 8, 2));

        MetricsQueryService service = serviceWithTurns(turns);

        MetricQuery allSystems = catalog.governQuery("AGT-002", null, from, to, "5m", Map.of())
                .withGrantedSystemKeys(List.of("sys-a", "sys-b"));
        MetricQueryResult allResult = service.queryGoverned(allSystems);
        assertThat(allResult.source()).isEqualTo("scoped-derived");
        assertThat(allResult.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(allResult.coverage()).isEqualTo("SPLIT_ONLY");
        assertThat(allResult.reason()).isEqualTo("DECISION_REQUIRED");
        assertThat(allResult.aggregatedValue()).isNull();
        assertThat(allResult.partialValue()).isNull();
        assertThat(allResult.thresholdStatus()).isEqualTo(MetricThresholdStatus.UNKNOWN);
        assertThat(allResult.perSystemValues().get("sys-a").value()).isEqualTo(1.0);
        assertThat(allResult.perSystemValues().get("sys-b").value()).isEqualTo(0.8);

        MetricQuery onlyA = catalog.governQuery("AGT-002", null, from, to, "5m", Map.of())
                .withSystemKey("sys-a")
                .withGrantedSystemKeys(List.of("sys-a", "sys-b"));
        MetricQueryResult aResult = service.queryGoverned(onlyA);
        assertThat(aResult.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(aResult.thresholdStatus()).isEqualTo(MetricThresholdStatus.OK);

        MetricQuery onlyB = catalog.governQuery("AGT-002", null, from, to, "5m", Map.of())
                .withSystemKey("sys-b")
                .withGrantedSystemKeys(List.of("sys-a", "sys-b"));
        MetricQueryResult bResult = service.queryGoverned(onlyB);
        assertThat(bResult.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(bResult.thresholdStatus()).isEqualTo(MetricThresholdStatus.RISK);
    }

    @Test
    void singleSystemWithMultipleProducersInSameBucketEvaluatesWeightedThreshold() {
        Instant bucket = to.minusSeconds(120);
        List<SettledTurnCohortQuery.ClosedTurn> turns = new ArrayList<>();
        // Two producers in same bucket: 19/20 + 20/20 = 39/40 = 97.5% (> 97% OK) -> wait: 96% = WARN
        // Let's test WARN: 19/20 + 29/30 = 48/50 = 96.0% (between 95% and 97% -> WARN)
        turns.addAll(makeTurns("sys-a", "prod-1", bucket, 19, 1));
        turns.addAll(makeTurns("sys-a", "prod-2", bucket, 29, 1));

        MetricsQueryService service = serviceWithTurns(turns);
        MetricQuery onlyA = catalog.governQuery("AGT-002", null, from, to, "5m", Map.of())
                .withSystemKey("sys-a")
                .withGrantedSystemKeys(List.of("sys-a"));
        MetricQueryResult result = service.queryGoverned(onlyA);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).hasSize(2);
        assertThat(result.thresholdStatus()).isEqualTo(MetricThresholdStatus.WARN);
    }

    @Test
    void noDataSystemRemainsUnknown() {
        MetricsQueryService service = serviceWithTurns(List.of());
        MetricQuery allSystems = catalog.governQuery("AGT-002", null, from, to, "5m", Map.of())
                .withGrantedSystemKeys(List.of("sys-a", "sys-b"));
        MetricQueryResult result = service.queryGoverned(allSystems);

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.thresholdStatus()).isEqualTo(MetricThresholdStatus.UNKNOWN);
    }
}
