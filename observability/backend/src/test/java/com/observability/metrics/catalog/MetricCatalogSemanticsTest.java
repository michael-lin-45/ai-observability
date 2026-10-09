package com.observability.metrics.catalog;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetricCatalogSemanticsTest {

    @Test
    void canonicalizesUnorderedTagListsButPreservesOrderedBuckets() {
        MetricCatalogDocument source = document(
                List.of("region", "service.name"),
                List.of(100.0, 500.0),
                List.of("old.name", "older.name"),
                Map.of("region", "cn", "tenant", "retail"));

        MetricCatalogDocument reordered = document(
                List.of("service.name", "region"),
                List.of(500.0, 100.0),
                List.of("older.name", "old.name"),
                new LinkedHashMap<>(Map.of("tenant", "retail", "region", "cn")));

        MetricCatalogDocument left = MetricCatalogSemantics.canonicalizeForComparison(source);
        MetricCatalogDocument right = MetricCatalogSemantics.canonicalizeForComparison(reordered);

        assertThat(left.payload().get("allowedTags"))
                .isEqualTo(List.of("region", "service.name"));
        assertThat(left.payload().get("legacyCanonicalNames"))
                .isEqualTo(List.of("old.name", "older.name"));
        assertThat(left).isNotEqualTo(right);

        MetricCatalogDocument sameOrder = document(
                List.of("service.name", "region"),
                List.of(100.0, 500.0),
                List.of("older.name", "old.name"),
                Map.of("region", "cn", "tenant", "retail"));
        assertThat(left).isEqualTo(MetricCatalogSemantics.canonicalizeForComparison(sameOrder));
    }

    @Test
    void canonicalIdentityDoesNotDependOnMapInsertionOrder() {
        MetricCatalogDocument first = document(List.of(), List.of(), List.of(),
                new LinkedHashMap<>(Map.of("region", "cn", "tenant", "retail")));
        MetricCatalogDocument second = document(List.of(), List.of(), List.of(),
                new LinkedHashMap<>(Map.of("tenant", "retail", "region", "cn")));

        assertThat(MetricCatalogSemantics.canonicalIdentity(first))
                .isEqualTo(MetricCatalogSemantics.canonicalIdentity(second));
    }

    @Test
    void diagnosticNormalizationDoesNotChangeCanonicalJsonOrHashVersion() {
        // 设计 75 DIAG-HASH-001（证伪测试）：诊断归一**不得**改动 canonicalJson ——
        // 它是 contentSha256 的基础；一旦改动就等于算法迁移，contentHashVersion 必须随之
        // 变号。本用例在 c2 路径（改 canonicalizeValue）下会变红，故能真正锁住算法边界。
        MetricCatalogDocument empty = document(List.of(), List.of(), List.of(), Map.of());
        MetricCatalogDocument sentinel = document(List.of(), List.of(), List.of(), Map.of());

        Map<String, Object> emptyPayload = new LinkedHashMap<>(empty.payload());
        emptyPayload.put("classification", "");
        Map<String, Object> sentinelPayload = new LinkedHashMap<>(sentinel.payload());
        sentinelPayload.put("classification", "NONE");

        assertThat(MetricCatalogSemantics.canonicalJson(List.of(withPayload(empty, emptyPayload))))
                .as("既有语义归一必须保持：空串与哨兵仍是不同值")
                .isNotEqualTo(MetricCatalogSemantics.canonicalJson(
                        List.of(withPayload(sentinel, sentinelPayload))));

        assertThat(MetricCatalogSemantics.canonicalizeForDiagnosis("classification", ""))
                .as("诊断归一把空串与哨兵视为等价")
                .isEqualTo(MetricCatalogSemantics.canonicalizeForDiagnosis("classification", "NONE"));
        assertThat(MetricCatalogSemantics.isNullSentinel("N/A")).isTrue();
        assertThat(MetricCatalogSemantics.isNullSentinel("WAITING_SOURCE")).isFalse();
        assertThat(MetricCatalogSemantics.CURRENT_HASH_VERSION).isEqualTo(2);
    }

    private static MetricCatalogDocument withPayload(
            MetricCatalogDocument source, Map<String, Object> payload) {
        return new MetricCatalogDocument(
                source.metricId(), source.dimension(), source.subDimension(), source.dataSource(),
                source.implementationMethod(), source.collection(), source.businessPriority(),
                source.implementationPriority(), source.implementationStatus(), source.displayName(),
                payload);
    }

    private static MetricCatalogDocument document(
            List<String> allowedTags,
            List<Double> buckets,
            List<String> legacyNames,
            Map<String, String> fixedTags) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("canonicalName", "metric.name");
        payload.put("allowedTags", allowedTags);
        payload.put("bucketsMs", buckets);
        payload.put("legacyCanonicalNames", legacyNames);
        payload.put("fixedTags", fixedTags);
        return new MetricCatalogDocument(
                "RUN-001", "D2", "Run", "OTel", "实时", "HIGH", "STANDARD",
                "AVAILABLE", "名称", payload);
    }
}
