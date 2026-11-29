package com.observability.metrics.catalog;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetricCatalogReleaseGateTest {

    private final MetricCatalogReleaseGate gate = new MetricCatalogReleaseGate();

    @Test
    void allowsPresentationOnlyChanges() {
        MetricCatalogDocument active = document("RUN-001", "ai.run.count", "COUNTER", List.of("service.name"));
        MetricCatalogDocument draft = copyWith(active, "displayName", "新的展示名称");

        MetricCatalogReleaseGate.ReleaseCheck result = gate.check(
                List.of(active), List.of(draft));

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.changes()).isEmpty();
    }

    @Test
    void requiresDeploymentWhenRuntimeContractChanges() {
        MetricCatalogDocument active = document("RUN-001", "ai.run.count", "COUNTER", List.of("service.name"));
        MetricCatalogDocument draft = copyWith(active, "canonicalName", "ai.run.count.v2");

        MetricCatalogReleaseGate.ReleaseCheck result = gate.check(
                List.of(active), List.of(draft));

        assertThat(result.status()).isEqualTo("REQUIRES_DEPLOYMENT");
        assertThat(result.changes())
                .extracting(MetricCatalogReleaseGate.TechnicalChange::field)
                .containsExactly("canonicalName");
        assertThat(result.message()).contains("RUN-001").contains("canonicalName");
    }

    @Test
    void treatsMetricSetChangesAsTechnicalContractChanges() {
        MetricCatalogDocument active = document("RUN-001", "ai.run.count", "COUNTER", List.of("service.name"));
        MetricCatalogDocument added = document("RUN-002", "ai.run.duration", "TIMER", List.of("service.name"));

        MetricCatalogReleaseGate.ReleaseCheck result = gate.check(
                List.of(active), List.of(active, added));

        assertThat(result.status()).isEqualTo("REQUIRES_DEPLOYMENT");
        assertThat(result.changes()).singleElement()
                .extracting(MetricCatalogReleaseGate.TechnicalChange::metricId)
                .isEqualTo("RUN-002");
    }

    @Test
    void ignoresOrderingOnlyChangesInUnorderedTechnicalCollections() {
        MetricCatalogDocument active = document("RUN-001", "ai.run.count", "COUNTER",
                List.of("service.name", "region"));
        MetricCatalogDocument draft = copyWith(active, "allowedTags", List.of("region", "service.name"));

        MetricCatalogReleaseGate.ReleaseCheck result = gate.check(List.of(active), List.of(draft));

        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.changes()).isEmpty();
    }

    @Test
    void rejectsBaselineStatusPromotionWhileOtherTechnicalFieldsOfTheSameMetricDiffer() {
        MetricCatalogDocument shipped = document("RUN-001", "ai.run.count", "COUNTER", List.of("service.name"));
        MetricCatalogDocument legacy = copyWith(shipped, "allowedTags", List.of("region"));
        MetricCatalogDocument active = copyWith(legacy, "status", "WAITING_SOURCE");

        assertThat(gate.check(List.of(active), List.of(legacy), List.of(shipped)).status())
                .isEqualTo(MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT);
        assertThat(gate.check(List.of(active), List.of(shipped), List.of(shipped)).status())
                .isEqualTo(MetricCatalogReleaseGate.READY);
    }

    @Test
    void rejectsDeletionWithoutAnExplicitShippedContract() {
        MetricCatalogDocument active = document("RUN-001", "ai.run.count", "COUNTER", List.of("service.name"));
        MetricCatalogDocument unrelated = document("RUN-002", "ai.run.duration", "TIMER", List.of("service.name"));

        assertThat(gate.check(List.of(active, unrelated), List.of(unrelated), List.of(unrelated)).status())
                .isEqualTo(MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT);
    }

    private static MetricCatalogDocument document(
            String metricId, String canonicalName, String instrument, List<String> allowedTags) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("metricId", metricId);
        payload.put("canonicalMetricId", metricId);
        payload.put("canonicalName", canonicalName);
        payload.put("instrument", instrument);
        payload.put("semanticType", "COUNT");
        payload.put("instrumentDescription", "desc");
        payload.put("unit", "1");
        payload.put("bucketsMs", List.of());
        payload.put("percentiles", List.of());
        payload.put("allowedTags", allowedTags);
        payload.put("fixedTags", Map.of());
        payload.put("status", "AVAILABLE");
        payload.put("legacyCanonicalNames", List.of());
        payload.put("displayName", "旧名称");
        return new MetricCatalogDocument(
                metricId, "D2", "Run", "OTel", "实时", "HIGH", "STANDARD",
                "AVAILABLE", "旧名称", payload);
    }

    private static MetricCatalogDocument copyWith(
            MetricCatalogDocument source, String field, Object value) {
        Map<String, Object> payload = new LinkedHashMap<>(source.payload());
        payload.put(field, value);
        String displayName = "displayName".equals(field) ? String.valueOf(value) : source.displayName();
        return new MetricCatalogDocument(
                source.metricId(), source.dimension(), source.subDimension(), source.dataSource(),
                source.implementationMethod(), source.collection(), source.businessPriority(),
                source.implementationPriority(), source.implementationStatus(), displayName, payload);
    }
}
