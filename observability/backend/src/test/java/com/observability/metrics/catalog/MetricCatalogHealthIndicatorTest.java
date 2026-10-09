package com.observability.metrics.catalog;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MetricCatalogHealthIndicatorTest {

    @Test
    void exposesBaselineDriftAsHealthyDiagnosticDetails() {
        MetricCatalogStore store = mock(MetricCatalogStore.class);
        when(store.baselineStatus()).thenReturn(new MetricCatalogStore.CatalogBaselineStatus(
                "EMBEDDED_AHEAD", "2026-09-14.4", "2026-09-11.9",
                "embedded-source", "db-source", "embedded-content", "db-content"));

        var health = new MetricCatalogHealthIndicator(store).health();

        assertThat(health.getStatus().getCode()).isEqualTo("UP");
        assertThat(health.getDetails())
                .containsEntry("status", "EMBEDDED_AHEAD")
                .containsEntry("baselineContentStatus", "EMBEDDED_AHEAD")
                .containsEntry("baselineTechnicalStatus", "EMBEDDED_AHEAD")
                .containsEntry("baselineDriftCount", 0)
                .containsEntry("embeddedVersion", "2026-09-14.4")
                .containsEntry("activeVersion", "2026-09-11.9")
                .containsEntry("embeddedContentSha256", "embedded-content")
                .containsEntry("activeContentSha256", "db-content");
    }

    @Test
    void reportsUnavailableCatalogAsUnknown() {
        MetricCatalogStore store = mock(MetricCatalogStore.class);
        when(store.baselineStatus()).thenThrow(new IllegalStateException("active missing"));

        var health = new MetricCatalogHealthIndicator(store).health();

        assertThat(health.getStatus().getCode()).isEqualTo("UNKNOWN");
        assertThat(health.getDetails()).containsEntry("status", "UNINITIALIZED");
    }

    @Test
    void exposesClassifiedContentDriftAndHeadlineFollowsTechnicalStatus() {
        // 设计 75：headline 由技术状态推导；内容差异按 nature 分类透传到机器可读面。
        MetricCatalogContentDiff.ContentChange change = new MetricCatalogContentDiff.ContentChange(
                "RUN-001", "semanticMappingVersion",
                MetricCatalogContentDiff.KEY_PRESENCE, "v1", "<missing>");
        MetricCatalogStore store = mock(MetricCatalogStore.class);
        when(store.baselineStatus()).thenReturn(new MetricCatalogStore.CatalogBaselineStatus(
                "MATCH", "2026-09-14.4", "2026-09-13.42",
                "embedded-source", "db-source", "embedded-content", "db-content",
                "EMBEDDED_AHEAD", "MATCH", List.of(),
                7, 6, Map.of(MetricCatalogContentDiff.KEY_PRESENCE, 6), List.of(change)));

        var health = new MetricCatalogHealthIndicator(store).health();

        assertThat(health.getDetails())
                .containsEntry("status", "MATCH")
                .containsEntry("baselineContentStatus", "EMBEDDED_AHEAD")
                .containsEntry("baselineTechnicalStatus", "MATCH")
                .containsEntry("contentDriftRawCount", 7)
                .containsEntry("contentDriftCount", 6)
                .containsEntry("contentDriftByNature", Map.of(MetricCatalogContentDiff.KEY_PRESENCE, 6))
                .containsEntry("contentDriftTopN", List.of(change));
    }
}
