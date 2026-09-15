package com.observability.metrics.catalog;

import org.junit.jupiter.api.Test;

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
}
