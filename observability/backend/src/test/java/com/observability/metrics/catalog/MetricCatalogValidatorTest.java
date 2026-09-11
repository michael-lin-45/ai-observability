package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MetricCatalogValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MetricCatalogValidator validator = new MetricCatalogValidator();

    @Test
    void rejectsAvailableWithoutImplementationEvidence() {
        MetricCatalogDocument source = document("RUN-024");
        Map<String, Object> payload = new LinkedHashMap<>(source.payload());
        payload.put("producerRef", "");
        payload.put("queryRef", "");
        payload.put("testRef", "");
        MetricCatalogDocument invalid = copy(source, "TST-001", "AVAILABLE", payload);

        MetricCatalogValidator.CatalogValidationReport report = validator.validate(List.of(invalid));

        assertThat(report.errors())
                .extracting(MetricCatalogValidator.CatalogValidationIssue::code)
                .contains("AVAILABLE_EVIDENCE_REQUIRED");
    }

    @Test
    void rejectsExternalDependencyPromotedToAvailable() {
        MetricCatalogDocument source = document("GOV-001");
        MetricCatalogDocument invalid = copy(
                source, source.metricId(), "AVAILABLE", new LinkedHashMap<>(source.payload()));

        assertThat(validator.validate(List.of(invalid)).errors())
                .extracting(MetricCatalogValidator.CatalogValidationIssue::code)
                .contains("EXTERNAL_DEPENDENCY_NOT_CONNECTED");
    }

    @Test
    void detectsDerivedDependencyCycle() {
        MetricCatalogDocument first = derived("TST-001", List.of("TST-002"));
        MetricCatalogDocument second = derived("TST-002", List.of("TST-001"));

        assertThat(validator.validate(List.of(first, second)).errors())
                .extracting(MetricCatalogValidator.CatalogValidationIssue::code)
                .contains("DERIVED_DEPENDENCY_CYCLE");
    }

    private MetricCatalogDocument document(String metricId) {
        return new BackendMetricCatalog().listCatalog().stream()
                .filter(entry -> entry.metricId().equals(metricId))
                .map(entry -> MetricCatalogDocument.fromEntry(entry, objectMapper))
                .findFirst()
                .orElseThrow();
    }

    private MetricCatalogDocument derived(String metricId, List<String> dependencies) {
        MetricCatalogDocument source = document("RUN-024");
        Map<String, Object> payload = new LinkedHashMap<>(source.payload());
        payload.put("metricId", metricId);
        payload.put("canonicalMetricId", metricId);
        payload.put("derivedSourceIds", new ArrayList<>(dependencies));
        return copy(source, metricId, "WAITING_SOURCE", payload);
    }

    private static MetricCatalogDocument copy(
            MetricCatalogDocument source,
            String metricId,
            String status,
            Map<String, Object> payload) {
        return new MetricCatalogDocument(
                metricId, source.dimension(), source.subDimension(), source.dataSource(),
                source.collection(), source.businessPriority(), source.implementationPriority(),
                status, source.displayName(), payload);
    }
}
