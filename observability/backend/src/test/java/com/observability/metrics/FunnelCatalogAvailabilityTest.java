package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FunnelCatalogAvailabilityTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void generatedYamlKeepsDesign24FunnelMetricsAvailableWithoutSloOverlay() {
        assertThat(catalog.catalogVersion()).isEqualTo("2026-09-12.1");

        Map<String, String> expectedNames = Map.of(
                "BUS-017", "搜索结果卡片点击率",
                "BUS-009", "业务办理启动用户数",
                "BUS-018", "业务引导办理次数",
                "BUS-012", "业务跳转转化率",
                "QLT-027", "兜底拒答触发率");
        expectedNames.forEach((metricId, displayName) -> {
            BackendMetricCatalog.MetricCatalogEntry entry = entry(metricId);
            assertThat(entry.status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
            assertThat(entry.displayName()).isEqualTo(displayName);
        });

        BackendMetricCatalog.MetricCatalogEntry run003 = entry("RUN-003");
        assertThat(run003.warningThreshold() == null || run003.warningThreshold().isBlank()).isTrue();
        assertThat(run003.riskThreshold() == null || run003.riskThreshold().isBlank()).isTrue();
        assertThat(run003.targetStatus()).isNotEqualTo(BackendMetricCatalog.TargetStatus.ACTIVE);
    }

    private BackendMetricCatalog.MetricCatalogEntry entry(String metricId) {
        return catalog.listCatalog().stream()
                .filter(item -> metricId.equals(item.metricId()))
                .findFirst()
                .orElseThrow();
    }
}
