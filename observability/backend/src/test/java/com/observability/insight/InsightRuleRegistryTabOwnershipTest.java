package com.observability.insight;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tab ownership of the 2026-12-12 redesign (WP-4): each metric is owned by exactly the tab the
 * design names, in the backend slice itself. Hiding a metric in the frontend is not enough — a
 * stray row still inflates the "有值 N" readiness count and travels in the snapshot.
 */
class InsightRuleRegistryTabOwnershipTest {

    private static Set<String> metricsOf(InsightRuleRegistry registry, InsightTabKey tab) {
        return registry.forTab(tab).stream().map(InsightRule::metricId).collect(Collectors.toSet());
    }

    @Test
    void accuracyKeepsRoutingLowConfidenceAndRefusalOnly() {
        InsightRuleRegistry registry = new InsightRuleRegistry();
        Set<String> accuracy = metricsOf(registry, InsightTabKey.ACCURACY);

        assertThat(accuracy).contains("QLT-024", "QLT-027");
        // Retrieval emptiness belongs to external calls; answer feedback belongs to satisfaction.
        assertThat(accuracy).doesNotContain("QLT-011", "QLT-021", "QLT-022", "QLT-023");
    }

    @Test
    void retrievalAndFeedbackMetricsHaveSingleOwners() {
        InsightRuleRegistry registry = new InsightRuleRegistry();
        List<InsightTabKey> tabsOf = List.of(InsightTabKey.values());

        for (String metric : List.of("QLT-011")) {
            assertThat(tabsOf.stream().filter(tab -> metricsOf(registry, tab).contains(metric)))
                    .as(metric).containsExactly(InsightTabKey.EXTERNAL_CALL);
        }
        for (String metric : List.of("QLT-021", "QLT-022", "QLT-023")) {
            assertThat(tabsOf.stream().filter(tab -> metricsOf(registry, tab).contains(metric)))
                    .as(metric).containsExactly(InsightTabKey.SATISFACTION);
        }
        assertThat(tabsOf.stream().filter(tab -> metricsOf(registry, tab).contains("QLT-027")))
                .containsExactly(InsightTabKey.DIAGNOSIS, InsightTabKey.ACCURACY);
    }
}
