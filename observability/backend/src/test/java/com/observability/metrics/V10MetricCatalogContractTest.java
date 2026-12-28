package com.observability.metrics;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class V10MetricCatalogContractTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void backendProjectionMustExposeTheCompleteTypedV10Contract() {
        assertThat(catalog.listCatalog()).hasSize(101);
        BackendMetricCatalog.MetricCatalogEntry security = catalog.listCatalog().stream()
                .filter(item -> item.metricId().equals("GOV-016"))
                .findFirst()
                .orElseThrow();

        assertThat(security.sourceSheet()).isEqualTo("D7_安全观测治理");
        assertThat(security.classification())
                .isEqualTo(BackendMetricCatalog.MetricClassification.RUNTIME_AUTHORIZATION_CONTROL);
        assertThat(security.governanceTier()).isEqualTo(BackendMetricCatalog.GovernanceTier.CORE);
        assertThat(security.displayTier()).isEqualTo(BackendMetricCatalog.DisplayTier.TOP_KPI);
        assertThat(security.targetStatus()).isEqualTo(BackendMetricCatalog.TargetStatus.WAITING_SOURCE);
        assertThat(security.dataPlane()).isNotBlank();

        BackendMetricCatalog.MetricCatalogEntry guardrail = catalog.listCatalog().stream()
                .filter(item -> item.metricId().equals("GOV-001"))
                .findFirst()
                .orElseThrow();
        assertThat(guardrail.dependencyOwner()).contains("安全围栏");
        assertThat(guardrail.missingContract()).contains("安全围栏系统未接入");

        BackendMetricCatalog.MetricCatalogEntry run024 = catalog.listCatalog().stream()
                .filter(item -> item.metricId().equals("RUN-024"))
                .findFirst()
                .orElseThrow();
        assertThat(run024.evidenceType()).isEqualTo("PROMETHEUS_RULE");
        assertThat(run024.producerRef()).contains("ObsChatModel.java");
        assertThat(run024.queryRef()).contains("MetricsQueryService.java");
        assertThat(run024.testRef()).contains("PrometheusGovernedMetricRuleContractTest.java");

        BackendMetricCatalog.MetricCatalogEnvelope envelope = catalog.catalogEnvelope();
        assertThat(envelope.catalogVersion()).isEqualTo("2026-12-28.1");
        assertThat(catalog.describe("BUS-015").status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
        assertThat(envelope.sourceSha256()).hasSize(64);
        assertThat(envelope.metrics()).hasSize(101);
    }

    @Test
    void backendProjectionMustMatchEveryGovernedYamlIdentityAndTier() throws Exception {
        Map<String, Object> root = loadRawCatalog();
        assertThat(catalog.catalogVersion()).isEqualTo(root.get("catalog_version"));
        assertThat(catalog.sourceSha256()).isEqualTo(root.get("source_sha256"));

        Map<String, BackendMetricCatalog.MetricCatalogEntry> actual = catalog.listCatalog().stream()
                .collect(Collectors.toMap(
                        BackendMetricCatalog.MetricCatalogEntry::metricId,
                        Function.identity()));
        for (Map<String, Object> expected : metricRows(root)) {
            BackendMetricCatalog.MetricCatalogEntry entry = actual.get(expected.get("id").toString());
            assertThat(entry).isNotNull();
            assertThat(entry.canonicalMetricId()).isEqualTo(expected.get("canonical_metric_id"));
            assertThat(entry.instrumentDescription()).isEqualTo(expected.get("instrument_description"));
            assertThat(entry.unit()).isEqualTo(expected.get("unit"));
            assertThat(entry.status().name()).isEqualTo(expected.get("status"));
            assertThat(entry.sourceSheet()).isEqualTo(expected.get("source_sheet"));
            assertThat(entry.dataPlane()).isEqualTo(expected.get("data_plane"));
            assertThat(entry.classification().name())
                    .isEqualTo(enumName(expected.get("classification"), "NONE"));
            assertThat(entry.governanceTier().name())
                    .isEqualTo(enumName(expected.get("governance_tier"), "NONE"));
            assertThat(entry.displayTier().name())
                    .isEqualTo(enumName(expected.get("display_tier"), "NONE"));
            assertThat(entry.implementationMethod()).isEqualTo(expected.get("implementation_method"));
            assertThat(entry.evidenceType()).isEqualTo(expected.get("evidence_type"));
            assertThat(entry.dependencyOwner()).isEqualTo(expected.get("dependency_owner"));
            assertThat(entry.missingContract()).isEqualTo(expected.get("missing_contract"));
        }
    }

    @Test
    void physicalNamesMustIncludeSafeLegacyNamesOnly() {
        assertThat(catalog.physicalCanonicalNames("GOV-001"))
                .containsExactlyInAnyOrder(
                        "ai.agent.security.policy.trigger.count",
                        "ai.agent.security.intercept.count");
        assertThat(catalog.physicalCanonicalNames("BUS-019"))
                .containsExactly("ai.agent.business.retrieval.empty.result.rate");
    }

    private static String enumName(Object raw, String fallback) {
        String value = raw == null ? "" : raw.toString().trim();
        if (value.isBlank()) {
            return fallback;
        }
        return switch (value) {
            case "通用安全围栏" -> "GENERAL_GUARDRAIL";
            case "共享安全治理" -> "SHARED_SECURITY_GOVERNANCE";
            case "业务合规判定器" -> "BUSINESS_COMPLIANCE_JUDGE";
            case "运行时授权控制" -> "RUNTIME_AUTHORIZATION_CONTROL";
            default -> value.toUpperCase();
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadRawCatalog() throws Exception {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (InputStream input = new ClassPathResource(
                "observability/metric-catalog-v1.yaml").getInputStream()) {
            Object raw = new Yaml(new SafeConstructor(options)).load(input);
            Map<String, Object> result = new LinkedHashMap<>();
            ((Map<?, ?>) raw).forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> metricRows(Map<String, Object> root) {
        return (List<Map<String, Object>>) root.get("metrics");
    }
}
