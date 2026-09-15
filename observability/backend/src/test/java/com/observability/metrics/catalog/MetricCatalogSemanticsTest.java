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
