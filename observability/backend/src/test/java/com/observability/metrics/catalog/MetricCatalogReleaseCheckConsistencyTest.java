package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.DisplayConfigRepository;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * D-1 defect A guard: the release-check endpoint must reflect draft completeness
 * validation, not only the ACTIVE→DRAFT technical diff.
 *
 * <p>When both ACTIVE and DRAFT omit a required field (e.g. {@code instrumentDescription}),
 * {@link MetricCatalogReleaseGate#check} sees no technical change and reports {@code READY},
 * yet {@link MetricCatalogValidator#validate} fails and {@code publish} is impossible. The
 * endpoint must therefore not report {@code READY} in that case.
 */
class MetricCatalogReleaseCheckConsistencyTest {

    private static final long ACTIVE_ID = 1L;
    private static final long DRAFT_ID = 2L;

    @Test
    void doesNotReportReadyWhenDraftFailsValidationEvenWithoutTechnicalDiff() {
        MetricCatalogDocument activeRow = rowMissingInstrumentDescription();
        MetricCatalogDocument draftRow = rowMissingInstrumentDescription();

        // Precondition: identical rows carry no ACTIVE→DRAFT technical diff, so the raw
        // gate alone reports READY — that is exactly the misleading signal behind D-1.
        assertThat(new MetricCatalogReleaseGate().check(List.of(activeRow), List.of(draftRow)).ready())
                .as("precondition: identical rows must produce no technical diff")
                .isTrue();

        MetricCatalogStore store = mock(MetricCatalogStore.class);
        when(store.activeVersion()).thenReturn(snapshot(ACTIVE_ID, "ACTIVE", "catalog-v1"));
        when(store.draftVersion()).thenReturn(snapshot(DRAFT_ID, "DRAFT", "catalog-v1-draft"));
        when(store.listAll(ACTIVE_ID)).thenReturn(List.of(activeRow));
        when(store.listAll(DRAFT_ID)).thenReturn(List.of(draftRow));

        MetricDictionaryService service = new MetricDictionaryService(
                store,
                new MetricCatalogValidator(),
                mock(MetricFactRepository.class),
                mock(AlertRuleRepository.class),
                mock(DisplayConfigRepository.class),
                new ObjectMapper());

        MetricCatalogReleaseGate.ReleaseCheck check = service.releaseCheck();

        assertThat(check.ready())
                .as("release-check must not report READY while the draft fails validation")
                .isFalse();
        assertThat(check.status()).isEqualTo(MetricCatalogReleaseGate.REQUIRES_DEPLOYMENT);
        assertThat(check.message()).contains("instrumentDescription");
        assertThat(check.changes())
                .extracting(MetricCatalogReleaseGate.TechnicalChange::field)
                .contains("instrumentDescription");
    }

    private static MetricCatalogDocument rowMissingInstrumentDescription() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("metricId", "RUN-001");
        payload.put("canonicalMetricId", "RUN-001");
        payload.put("canonicalName", "ai.run.count");
        payload.put("instrument", "COUNTER");
        payload.put("semanticType", "COUNT");
        // instrumentDescription is intentionally omitted: mirrors the DB rows behind D-1.
        payload.put("unit", "1");
        payload.put("bucketsMs", List.of());
        payload.put("percentiles", List.of());
        payload.put("allowedTags", List.of("service.name"));
        payload.put("fixedTags", Map.of());
        payload.put("status", "WAITING_SOURCE");
        payload.put("legacyCanonicalNames", List.of());
        payload.put("displayName", "运行次数");
        return new MetricCatalogDocument(
                "RUN-001", "D2", "Run", "OTel", "实时",
                "HIGH", "STANDARD", "WAITING_SOURCE", "运行次数", payload);
    }

    private static MetricCatalogStore.VersionSnapshot snapshot(long id, String state, String code) {
        return new MetricCatalogStore.VersionSnapshot(
                id, code, state, "BOOTSTRAP_YAML", "source-sha", "content-sha",
                null, 1, 0L, Instant.parse("2026-09-14T00:00:00Z"), null, "");
    }
}
