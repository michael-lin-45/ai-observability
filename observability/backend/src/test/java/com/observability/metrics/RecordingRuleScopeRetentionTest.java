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
    void noStartedSystemCannotBorrowAnotherSystemsDenominatorForSameModel() {
        Instant at = Instant.parse("2026-10-03T02:00:00Z");
        var catalog = new BackendMetricCatalog();
        var target = catalog.governQuery("REL-018", null, at.minusSeconds(300), at, "5m", Map.of())
                .withGrantedSystemKeys(List.of("a", "b"));
        var rules = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator());
        var result = rules.evaluate(target, query -> {
            boolean failure = RecordingRuleDerivedQuery.RAW_LLM_CALL_FAILED.equals(query.metricId());
            boolean authorizedStart = "a".equals(query.systemKey()) && !failure;
            boolean isolatedFailure = "b".equals(query.systemKey()) && failure;
            if (!authorizedStart && !isolatedFailure) return MetricQueryResult.noData(query, "fixture");
            var point = new MetricPoint(at, authorizedStart ? 3d : 1d, null, null,
                    null, null, null, Map.of("model", "same-model", "model_kind", "GENERATION",
                            "invocation_scene", "ONLINE"));
            return new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(), List.of(point),
                    MetricDataStatus.FRESH, at, 0, "fixture");
        });
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isZero();
            assertThat(point.count()).isEqualTo(3d);
            assertThat(point.systemKey()).isEqualTo("a");
        });
        assertThat(result.sourceStates()).containsEntry("b", MetricDataStatus.NO_DATA);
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

    // 2026-12-13 decision, all-systems scope: a valid value in the period is data.
    private static MetricQueryResult report(MetricQuery q,String system,Instant at,MetricDataStatus state,Instant updated) {
        return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                List.of(new MetricPoint(at,1.0,null,null,null,null,null,Map.of(),system)),state,updated,60,"fixture");
    }
    private static MetricQuery twoSystems() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        return new BackendMetricCatalog().governQuery("RUN-014",null,at.minusSeconds(300),at,"5m",Map.of())
                .withGrantedSystemKeys(List.of("a","b"));
    }
    @Test
    void aFreshSystemKeepsTheMergedResultFreshWhenItsSiblingOnlyHasOldValues() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z"),old=at.minusSeconds(7200);
        var result=ScopedMetricQueryResults.queryEachSystem(twoSystems(),q -> "b".equals(q.systemKey())
                ? report(q,"b",at,MetricDataStatus.STALE,old) : report(q,"a",at,MetricDataStatus.FRESH,at));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.sourceStates()).containsEntry("a",MetricDataStatus.FRESH).containsEntry("b",MetricDataStatus.STALE);
        assertThat(result.points()).hasSize(2);
        // The stale sibling does not lend its age to a fresh merged result.
        assertThat(result.sourceUpdatedAt()).isEqualTo(at);
        assertThat(result.freshnessSeconds()).isEqualTo(60L);
    }
    @Test
    void aSystemWithoutValuesDoesNotReplaceAFreshOrStaleReportingSystem() {
        Instant at=Instant.parse("2026-10-03T02:00:00Z");
        var fresh=ScopedMetricQueryResults.queryEachSystem(twoSystems(),q -> "b".equals(q.systemKey())
                ? MetricQueryResult.waitingExternal(q,"fixture") : report(q,"a",at,MetricDataStatus.FRESH,at));
        assertThat(fresh.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(fresh.sourceStates()).containsEntry("b",MetricDataStatus.WAITING_EXTERNAL);
        var onlyOld=ScopedMetricQueryResults.queryEachSystem(twoSystems(),q -> "a".equals(q.systemKey())
                ? MetricQueryResult.noData(q,"fixture") : report(q,"b",at,MetricDataStatus.STALE,at.minusSeconds(7200)));
        // No fresh value exists, so the reporting system's own state stands.
        assertThat(onlyOld.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(onlyOld.sourceUpdatedAt()).isEqualTo(at.minusSeconds(7200));
    }
    @Test
    void noValidValueAnywhereKeepsTheStrongestDeclaredState() {
        var result=ScopedMetricQueryResults.queryEachSystem(twoSystems(),q -> "b".equals(q.systemKey())
                ? MetricQueryResult.noData(q,"fixture") : MetricQueryResult.waitingExternal(q,"fixture"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
        assertThat(result.points()).isEmpty();
    }
}
