package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FunnelCatalogAvailabilityTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void generatedYamlKeepsDesign24FunnelMetricsAvailableAndSeedsSloOnlyWhereTheWorkbookDeclaresIt() {
        assertThat(catalog.catalogVersion()).isEqualTo("2026-09-13.3");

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

        // Round-2 SLO seeding (catalog 2026-09-13.3) binds thresholds only where the workbook
        // carries a numeric pair. RUN-003 is seeded, and its machine pair is the P95 rung of the
        // P50/P95/P99 ladder (the full ladder lives in the descriptive target text);
        // BUS-009 must still report no SLO overlay, so an accidental blank-then-default cannot be
        // mistaken for a real target.
        BackendMetricCatalog.MetricCatalogEntry run003 = entry("RUN-003");
        assertThat(run003.warningThreshold()).isEqualTo("5000");
        assertThat(run003.riskThreshold()).isEqualTo("10000");
        assertThat(run003.targetStatus()).isEqualTo(BackendMetricCatalog.TargetStatus.ACTIVE);
        assertThat(run003.thresholdOperator()).isEqualTo(BackendMetricCatalog.ThresholdOperator.LTE);

        BackendMetricCatalog.MetricCatalogEntry bus009 = entry("BUS-009");
        assertThat(bus009.warningThreshold() == null || bus009.warningThreshold().isBlank()).isTrue();
        assertThat(bus009.riskThreshold() == null || bus009.riskThreshold().isBlank()).isTrue();
        assertThat(bus009.targetStatus()).isNotEqualTo(BackendMetricCatalog.TargetStatus.ACTIVE);
    }

    private BackendMetricCatalog.MetricCatalogEntry entry(String metricId) {
        return catalog.listCatalog().stream()
                .filter(item -> metricId.equals(item.metricId()))
                .findFirst()
                .orElseThrow();
    }
}
