package com.observability.metrics;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class RecordingRuleScopeRetentionTest {
    @Test
    void anUnavailableGrantedSystemCannotBeHiddenByAnotherSystemsFreshPoints() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        MetricQuery target=new BackendMetricCatalog().governQuery("REL-018",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
        var result=ScopedMetricQueryResults.queryEachSystem(target,q -> "b".equals(q.systemKey())
                ? MetricQueryResult.unavailable(q,"fixture")
                : new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),List.of(new MetricPoint(at,0.5,null,null,
                null,null,null,Map.of(),"a")),MetricDataStatus.FRESH,at,0,"fixture"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.UNAVAILABLE);
        assertThat(result.points()).singleElement().extracting(MetricPoint::systemKey).isEqualTo("a");
    }

    @Test
    void emptyWaitingResultsKeepTheirSourceStateInsteadOfBecomingNoData() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        MetricQuery target=new BackendMetricCatalog().governQuery("REL-018",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
        assertThat(ScopedMetricQueryResults.queryEachSystem(target,q -> MetricQueryResult.waitingExternal(q,"fixture")).status())
                .isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
    }
    @Test
    void ratiosKeepEachSystemsNumeratorAndDenominatorTogether() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        BackendMetricCatalog catalog=new BackendMetricCatalog();
        MetricQuery target=catalog.governQuery("REL-018",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
        RecordingRuleDerivedQuery rules=new RecordingRuleDerivedQuery(catalog,new DerivedMetricEvaluator());
        MetricQueryResult result=rules.evaluate(target,q -> {
            boolean failed=RecordingRuleDerivedQuery.RAW_LLM_CALL_FAILED.equals(q.metricId());
            List<MetricPoint> points=new ArrayList<>();
            for(String system:q.readableSystemKeys()) {
                double value="a".equals(system) ? (failed?1:2) : 1;
                points.add(new MetricPoint(at,value,value,value,null,null,null,Map.of("system_key",system)));
            }
            return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),points,
                    MetricDataStatus.FRESH,at,0,"fixture");
        });
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(2.0 / 3.0);
            assertThat(point.count()).isEqualTo(3.0);
        });
    }

    @Test
    void anEmptySystemDoesNotClearAnotherSystemsPoints() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        MetricQuery target=new BackendMetricCatalog().governQuery("RUN-014",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
        var result=ScopedMetricQueryResults.queryEachSystem(target,q -> "b".equals(q.systemKey())
                ? MetricQueryResult.noData(q,"fixture")
                : new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),List.of(new MetricPoint(at,12.0,null,12.0,
                null,null,null,Map.of(),"a")),MetricDataStatus.FRESH,at,0,"fixture"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.sourceStates()).containsEntry("b",MetricDataStatus.NO_DATA);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(12.0);
    }
}
