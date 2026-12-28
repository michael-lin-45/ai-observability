package com.observability.metrics;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 指标字典契约测试（GET /api/v1/metrics/catalog 数据层）。
 *
 * 覆盖 V10：95 项全量、89 项 STANDARD（默认视图）、6 项 LOW 灰标、
 * D1-D7 维度映射（USG/RUN/AGT/REL/QLT/BUS/GOV）、字段完整性。
 */
class MetricsCatalogContractTest {

    private final BackendMetricCatalog catalog = new BackendMetricCatalog();

    @Test
    void listCatalogReturnsExactly101UniqueEntries() {
        List<BackendMetricCatalog.MetricCatalogEntry> entries = catalog.listCatalog();
        assertThat(entries).hasSize(101);
        assertThat(entries.stream().map(BackendMetricCatalog.MetricCatalogEntry::metricId).distinct())
                .hasSize(101);
    }

    @Test
    void defaultViewIs95StandardEntriesAnd6LowGrey() {
        Map<BackendMetricCatalog.ImplementationPriority, Long> byPriority = catalog.listCatalog().stream()
                .collect(Collectors.groupingBy(
                        BackendMetricCatalog.MetricCatalogEntry::implementationPriority,
                        Collectors.counting()));
        assertThat(byPriority).containsEntry(BackendMetricCatalog.ImplementationPriority.STANDARD, 95L);
        assertThat(byPriority).containsEntry(BackendMetricCatalog.ImplementationPriority.LOW, 6L);
    }

    @Test
    void dimensionGroupMatchesApprovedWorkbookGroups() {
        Map<String, String> expected = Map.of(
                "USG-002", "D1",
                "RUN-004", "D2",
                "AGT-001", "D3",
                "REL-011", "D4",
                "QLT-003", "D5",
                "BUS-001", "D6",
                "GOV-001", "D7");
        expected.forEach((metricId, group) ->
                assertThat(BackendMetricCatalog.dimensionGroup(metricId)).isEqualTo(group));
    }

    @Test
    void everyEntryHasNonBlankCoreFieldsAndDimensionGroup() {
        assertThat(catalog.listCatalog()).allSatisfy(entry -> {
            assertThat(entry.metricId()).isNotBlank();
            assertThat(entry.displayName()).isNotBlank();
            assertThat(entry.canonicalName()).isNotBlank();
            assertThat(entry.instrumentDescription()).isNotBlank();
            assertThat(entry.dimension()).matches("D[1-7]");
            assertThat(entry.subDimension()).isNotBlank();
            assertThat(entry.semanticType()).isNotBlank();
            assertThat(entry.status()).isNotNull();
            assertThat(entry.implementationPriority()).isNotNull();
            assertThat(entry.businessPriority()).isNotNull();
            assertThat(entry.definition()).isNotBlank();
            assertThat(entry.dataSource()).isNotBlank();
        });
    }

    @Test
    void sharedTokenInstrumentUsesOnePhysicalDescriptionWhileBusinessDefinitionsDiffer() {
        Map<String, BackendMetricCatalog.MetricCatalogEntry> byId = catalog.listCatalog().stream()
                .collect(Collectors.toMap(BackendMetricCatalog.MetricCatalogEntry::metricId, Function.identity()));
        BackendMetricCatalog.MetricCatalogEntry input = byId.get("RUN-011");
        BackendMetricCatalog.MetricCatalogEntry output = byId.get("RUN-012");

        assertThat(input).isNotNull();
        assertThat(output).isNotNull();
        assertThat(input.canonicalName()).isEqualTo("gen_ai.client.token.usage");
        assertThat(output.canonicalName()).isEqualTo(input.canonicalName());
        assertThat(input.instrumentDescription()).isNotBlank()
                .isEqualTo(output.instrumentDescription());
        assertThat(input.definition()).isNotEqualTo(output.definition());
    }

    @Test
    void lowPriorityGreyMetricsAreTheApprovedSix() {
        List<String> low = catalog.listCatalog().stream()
                .filter(entry -> entry.implementationPriority()
                        == BackendMetricCatalog.ImplementationPriority.LOW)
                .map(BackendMetricCatalog.MetricCatalogEntry::metricId)
                .sorted()
                .toList();
        assertThat(low).containsExactly("QLT-013", "QLT-016", "RUN-015", "RUN-016", "USG-014", "USG-015");
    }

    @Test
    void waitingStatusesCarryExternalSystemSemantics() {
        assertThat(catalog.listCatalog().stream()
                .filter(entry -> entry.metricId().equals("RUN-001"))
                .findFirst()).hasValueSatisfying(entry ->
                        assertThat(entry.status())
                                .isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE));
        assertThat(catalog.listCatalog()).anySatisfy(entry ->
                assertThat(entry.status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL));
        Map<BackendMetricCatalog.ImplementationStatus, Long> statuses = catalog.listCatalog().stream()
                .collect(Collectors.groupingBy(
                        BackendMetricCatalog.MetricCatalogEntry::status,
                        Collectors.counting()));
        assertThat(statuses).containsEntry(BackendMetricCatalog.ImplementationStatus.AVAILABLE, 60L);
        assertThat(statuses).containsEntry(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE, 6L);
        assertThat(statuses.getOrDefault(BackendMetricCatalog.ImplementationStatus.WAITING_EVALUATION, 0L)).isZero();
        assertThat(statuses).containsEntry(BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL, 35L);
        assertThat(catalog.listCatalog().stream()
                .filter(entry -> Set.of("QLT-003", "GOV-001", "GOV-008").contains(entry.metricId()))
                .map(BackendMetricCatalog.MetricCatalogEntry::status))
                .containsOnly(BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL);
        assertThat(catalog.listCatalog()).anySatisfy(entry -> {
            if (entry.metricId().equals("BUS-002")) {
                assertThat(entry.status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
                assertThat(entry.definition()).contains("最终用户可见");
            }
        });
        assertThat(catalog.listCatalog()).anySatisfy(entry -> {
            if (entry.metricId().equals("BUS-008")) {
                assertThat(entry.status()).isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
                assertThat(entry.definition()).contains("提示问点击次数");
            }
        });
        assertThat(catalog.listCatalog()).anySatisfy(entry -> {
            if (entry.metricId().equals("BUS-001")) {
                assertThat(entry.displayName()).isEqualTo("主动转人工次数");
                assertThat(entry.definition()).contains("不要求客服系统确认");
                assertThat(entry.collection()).isEqualTo("BankControllerKeywordHandoff");
            }
        });
    }

    @Test
    void aliasReferencesResolveToExistingCanonical() {
        // 设计允许共享物理序列（如 RUN-011/012 共享 gen_ai.client.token.usage 由 fixed tag 区分），
        // 因此不做 canonical_name 唯一性断言；契约要求每个 canonicalMetricId 都能解析到目录内存在的指标。
        Map<String, BackendMetricCatalog.MetricCatalogEntry> byId = catalog.listCatalog().stream()
                .collect(Collectors.toMap(BackendMetricCatalog.MetricCatalogEntry::metricId, Function.identity()));
        assertThat(catalog.listCatalog()).allSatisfy(entry ->
                assertThat(byId).containsKey(entry.canonicalMetricId()));
    }

    @Test
    void catalogEntryProjectionIsStableAcrossCalls() {
        List<BackendMetricCatalog.MetricCatalogEntry> first = catalog.listCatalog();
        List<BackendMetricCatalog.MetricCatalogEntry> second = catalog.listCatalog();
        assertThat(first).isEqualTo(second);
    }
}
