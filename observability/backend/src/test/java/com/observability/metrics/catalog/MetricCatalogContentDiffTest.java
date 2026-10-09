package com.observability.metrics.catalog;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 设计 75 §6.2：YAML 基线与 DB ACTIVE 的内容差异必须按 {@code nature} 分类，
 * 且「表示差异」归一、「键存在性/真实值变化」保留可见。
 */
class MetricCatalogContentDiffTest {

    @Test
    void nullSentinelDifferencesAreNormalizedAndExcludedFromResidual() {
        // DIAG-NORM-001：空串 vs 哨兵 NONE 属表示差异，归一等价。
        MetricCatalogDocument baseline = document("RUN-001", Map.of("classification", ""));
        MetricCatalogDocument active = document("RUN-001", Map.of("classification", "NONE"));

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(List.of(baseline), List.of(active));

        assertThat(report.byNature()).containsEntry(MetricCatalogContentDiff.NULL_SENTINEL, 1);
        assertThat(report.rawCount()).isEqualTo(1);
        assertThat(report.residualCount()).isZero();
    }

    @Test
    void orderingOnlyDifferencesInUnorderedCollectionsAreSemanticallyEqual() {
        // DIAG-NORM-002：allowedTags 仅顺序不同 ⇒ 语义等价。
        MetricCatalogDocument baseline = document("RUN-001",
                Map.of("allowedTags", List.of("service.name", "region")));
        MetricCatalogDocument active = document("RUN-001",
                Map.of("allowedTags", List.of("region", "service.name")));

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(List.of(baseline), List.of(active));

        assertThat(report.byNature()).containsEntry(MetricCatalogContentDiff.SET_ORDER, 1);
        assertThat(report.rawCount()).isEqualTo(1);
        assertThat(report.residualCount()).isZero();
    }

    @Test
    void yamlOnlyKeyIsReportedAsKeyPresenceResidual() {
        // DIAG-NORM-003：DB 侧缺失 semanticMappingVersion（溯源键）必须显式可见，
        // 不得被内容状态吞掉。
        Map<String, Object> baselinePayload = new LinkedHashMap<>();
        baselinePayload.put("semanticMappingVersion", "v1");
        Map<String, Object> activePayload = new LinkedHashMap<>();

        MetricCatalogContentDiff.ContentDiffReport report = MetricCatalogContentDiff.compare(
                List.of(document("RUN-001", baselinePayload)),
                List.of(document("RUN-001", activePayload)));

        assertThat(report.byNature()).containsEntry(MetricCatalogContentDiff.KEY_PRESENCE, 1);
        assertThat(report.residualCount()).isEqualTo(1);
        assertThat(report.topN()).singleElement().satisfies(change -> {
            assertThat(change.metricId()).isEqualTo("RUN-001");
            assertThat(change.field()).isEqualTo("semanticMappingVersion");
            assertThat(change.nature()).isEqualTo(MetricCatalogContentDiff.KEY_PRESENCE);
        });
    }

    @Test
    void dimensionLabelVersusCodeIsRepresentationResidual() {
        // DIAG-NORM-004：dimension 两侧表示不同（标签 vs 代码）⇒ 保留为可行动差异。
        MetricCatalogDocument baseline = document("RUN-001", Map.of("dimension", "运行"));
        MetricCatalogDocument active = document("RUN-001", Map.of("dimension", "D2"));

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(List.of(baseline), List.of(active));

        assertThat(report.byNature()).containsEntry(MetricCatalogContentDiff.REPRESENTATION, 1);
        assertThat(report.residualCount()).isEqualTo(1);
    }

    @Test
    void realValueChangeIsCountedAsResidual() {
        // DIAG-NORM-005：真实值变化计入残留。
        MetricCatalogDocument baseline = document("RUN-001", Map.of("displayName", "旧名称"));
        MetricCatalogDocument active = document("RUN-001", Map.of("displayName", "新名称"));

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(List.of(baseline), List.of(active));

        assertThat(report.byNature()).containsEntry(MetricCatalogContentDiff.VALUE_CHANGE, 1);
        assertThat(report.residualCount()).isEqualTo(1);
    }

    @Test
    void topNIsTruncatedButCountsAreNot() {
        // DIAG-COUNT-001：明细截断到 20 条，但计数不截断。
        List<MetricCatalogDocument> baseline = new ArrayList<>();
        List<MetricCatalogDocument> active = new ArrayList<>();
        for (int index = 0; index < 25; index++) {
            String metricId = String.format("RUN-%03d", index);
            baseline.add(document(metricId, Map.of("displayName", "旧-" + metricId)));
            active.add(document(metricId, Map.of("displayName", "新-" + metricId)));
        }

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(baseline, active, 20);

        assertThat(report.topN()).hasSize(20);
        assertThat(report.rawCount()).isEqualTo(25);
        assertThat(report.residualCount()).isEqualTo(25);
    }

    @Test
    void identicalCatalogsProduceEmptyReportWithStableNatureKeys() {
        MetricCatalogDocument row = document("RUN-001", Map.of("displayName", "名称"));

        MetricCatalogContentDiff.ContentDiffReport report =
                MetricCatalogContentDiff.compare(List.of(row), List.of(row));

        assertThat(report.rawCount()).isZero();
        assertThat(report.residualCount()).isZero();
        assertThat(report.residualEmpty()).isTrue();
        assertThat(report.topN()).isEmpty();
        assertThat(report.byNature()).hasSize(5);
        assertThat(report.byNature().values()).containsOnly(0);
    }

    private static MetricCatalogDocument document(String metricId, Map<String, Object> payload) {
        Map<String, Object> full = new LinkedHashMap<>();
        full.put("metricId", metricId);
        full.put("displayName", "名称-" + metricId);
        full.putAll(payload);
        return new MetricCatalogDocument(
                metricId, "D2", "Run", "OTel", "实时",
                "HIGH", "STANDARD", "AVAILABLE", "名称-" + metricId, full);
    }
}
