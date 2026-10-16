package com.observability.insight;

import com.observability.metrics.*;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

/** Breaks if v2 drops the explicit rule-only fallback or silently omits fact-source state. */
class InsightEnrichmentContractTest {
    static final Instant NOW = Instant.parse("2026-10-13T10:00:00Z");

    @Test void currentFindingsDeclareRuleOnlyWhenNoModelIsConfigured() {
        var snapshot = snapshot();
        assertThat(snapshot.topInsights()).isNotEmpty();
        for (var finding : snapshot.topInsights()) {
            assertThat(finding.get("explanation")).isInstanceOf(Map.class);
            var explanation = (Map<?, ?>) finding.get("explanation");
            assertThat(explanation.get("status")).isEqualTo("RULE_ONLY");
            assertThat(explanation.get("reason")).isEqualTo("NOT_CONFIGURED");
            assertThat(finding.get("conclusion")).isNotNull();
        }
    }

    @Test void overviewAndEveryTabExposeSameExplicitFactEvidenceState() {
        var snapshot = snapshot();
        assertThat(snapshot.toMap()).containsKeys("fact_evidence_refs", "factEvidenceStatus");
        assertThat(snapshot.toMap().get("fact_evidence_refs")).isEqualTo(List.of());
        assertThat(snapshot.toMap().get("factEvidenceStatus")).isEqualTo("NOT_CONFIGURED");
        for (var tab : InsightTabKey.values()) {
            var view = snapshot.tabMap(tab.key(), List.of(), List.of(), List.of());
            assertThat(view.get("fact_evidence_refs")).isEqualTo(snapshot.toMap().get("fact_evidence_refs"));
            assertThat(view.get("factEvidenceStatus")).isEqualTo("NOT_CONFIGURED");
        }
    }

    @Test void findingReferencesStableWindowFactsWithoutClaimingCausality() {
        String ref="fact-v1:"+"a".repeat(64);
        var facts=mock(InsightFactEvidenceService.class);
        when(facts.read(any(),any())).thenReturn(new InsightFactEvidenceService.Result(
                List.of(Map.of("refId",ref,"relation","WINDOW_CONTEXT")),"AVAILABLE"));
        var snapshot=snapshot(facts);
        assertThat(snapshot.topInsights()).isNotEmpty();
        for(var finding:snapshot.topInsights()) {
            assertThat(finding.get("fact_evidence_refs")).isEqualTo(List.of(ref));
            assertThat(finding.get("factEvidenceRelation")).isEqualTo("WINDOW_CONTEXT");
            assertThat(finding).doesNotContainKeys("safe_projection_json","event_payload");
        }
    }

    private InsightSnapshot snapshot() { return snapshot(null); }
    private InsightSnapshot snapshot(InsightFactEvidenceService facts) {
        var metrics = mock(MetricsQueryService.class);
        when(metrics.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            Map<String, MetricQueryResult> result = new LinkedHashMap<>();
            queries.forEach((id,q) -> result.put(id, new MetricQueryResult(id,q.canonicalName(),q.window(),
                    List.of(new MetricPoint(q.to().minusSeconds(10),50_000d,40d,2_000_000d,50_000d,50_000d,50_000d,Map.of())),
                    MetricDataStatus.FRESH,q.to(),30,"sql")));
            return result;
        });
        var service=facts==null ? new InsightSnapshotService(new BackendMetricCatalog(),metrics,new InsightRuleRegistry())
                : new InsightSnapshotService(new BackendMetricCatalog(),metrics,new InsightRuleRegistry(),InsightExplanationService.unconfigured(),facts);
        return service.build("30m",NOW,InsightScopeContext.of(List.of("system-a"),"revision-1"));
    }
}
