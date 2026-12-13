package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.model.DisplayConfigRecord;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.DisplayConfigRepository;
import com.observability.repository.MetricCatalogEntryRepository;
import com.observability.repository.MetricCatalogImportJobRepository;
import com.observability.repository.MetricCatalogVersionRepository;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.util.LinkedHashMap;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricCatalogPublishIntegrationTest {

    @Autowired MetricCatalogVersionRepository versions;
    @Autowired MetricCatalogEntryRepository entries;
    @Autowired MetricCatalogImportJobRepository imports;
    @Autowired MetricFactRepository facts;
    @Autowired AlertRuleRepository alerts;
    @Autowired DisplayConfigRepository displays;

    private MetricCatalogStore store;
    private MetricDictionaryService service;
    private BackendMetricCatalog catalog;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        catalog = new BackendMetricCatalog();
        store = new MetricCatalogStore(versions, entries, imports, mapper, catalog);
        store.initializeIfEmpty();
        service = new MetricDictionaryService(
                store, new MetricCatalogValidator(), facts, alerts, displays, mapper, catalog);
    }

    @Test
    void publishesValidatedDraftAndAtomicallyReplacesRuntimeSnapshot() {
        MetricCatalogDocument current = service.getDraft("RUN-024");
        LinkedHashMap<String, Object> payload = new LinkedHashMap<>(current.payload());
        payload.put("displayName", "单轮平均总 Token");
        MetricCatalogDocument changed = new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(),
                "单轮平均总 Token", payload);
        long revision = store.draftVersion().revision();
        service.updateDraft("RUN-024", changed, revision);

        MetricDictionaryService.PublishResult result = service.publishDraft(
                "rename RUN-024", store.draftVersion().revision());

        // Publishing increments the embedded version and seeds a draft from the new active snapshot.
        assertThat(result.active().versionCode()).isEqualTo("2026-12-12.2");
        assertThat(store.activeVersion().versionCode()).isEqualTo(result.active().versionCode());
        assertThat(store.draftVersion().versionCode()).isEqualTo(result.active().versionCode() + "-draft");
        assertThat(catalog.catalogVersion()).isEqualTo(result.active().versionCode());
        assertThat(catalog.listCatalog())
                .filteredOn(entry -> entry.metricId().equals("RUN-024"))
                .singleElement()
                .extracting(BackendMetricCatalog.MetricCatalogEntry::displayName)
                .isEqualTo("单轮平均总 Token");
    }

    @Test
    void publishesDraftWhoseImportedPayloadUsesBlankStringsForUnsetEnums() {
        List<MetricCatalogDocument> draft = store.listAll(store.draftVersion().id());
        List<MetricCatalogDocument> imported = draft.stream().map(row -> {
            Map<String, Object> payload = new LinkedHashMap<>(row.payload());
            payload.put("targetStatus", "");
            payload.put("thresholdOperator", "");
            payload.put("target", "");
            return new MetricCatalogDocument(
                    row.metricId(), row.dimension(), row.subDimension(), row.dataSource(),
                    row.implementationMethod(), row.collection(), row.businessPriority(),
                    row.implementationPriority(), row.implementationStatus(), row.displayName(), payload);
        }).toList();
        store.replaceDraft(imported, store.draftVersion().revision());

        MetricDictionaryService.PublishResult result = service.publishDraft(
                "整表导入保留空枚举字面量", store.draftVersion().revision());

        assertThat(result.active().versionCode()).isEqualTo("2026-12-12.2");
        assertThat(catalog.catalogVersion()).isEqualTo(result.active().versionCode());
        assertThat(catalog.describe("RUN-003").targetStatus())
                .isEqualTo(BackendMetricCatalog.TargetStatus.UNSET);
        assertThat(catalog.describe("RUN-003").thresholdOperator())
                .isEqualTo(BackendMetricCatalog.ThresholdOperator.NONE);
    }

    @Test
    void blocksPublishWhenDraftRemovesAMetricReferencedByDisplayConfig() {
        DisplayConfigRecord display = new DisplayConfigRecord();
        display.setId(1L);
        display.setPayloadJson("{\"dashboard\":{\"zones\":[{\"id\":\"A\",\"cards\":[{\"primary\":{\"expr\":\"RUN-024\"}}]}]}}");
        display.setVersion(1);
        display.setUpdatedAt(Instant.parse("2026-09-11T00:00:00Z"));
        displays.save(display);

        long revision = store.draftVersion().revision();
        store.replaceDraft(
                store.listAll(store.draftVersion().id()).stream()
                        .filter(row -> !"RUN-024".equals(row.metricId()))
                        .toList(),
                revision);

        assertThatThrownBy(() -> service.publishDraft(
                "remove RUN-024", store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("RUN-024")
                .hasMessageContaining("display_config");
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-12-12.1");
        assertThat(catalog.catalogVersion()).isEqualTo(store.activeVersion().versionCode());
    }

    @Test
    void blocksPublishWhenRuntimeTechnicalContractChanges() {
        MetricCatalogDocument current = service.getDraft("RUN-024");
        LinkedHashMap<String, Object> payload = new LinkedHashMap<>(current.payload());
        payload.put("canonicalName", "ai.agent.token.total.changed");
        MetricCatalogDocument changed = new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(), current.displayName(), payload);
        service.updateDraft("RUN-024", changed, store.draftVersion().revision());

        assertThat(service.releaseCheck().status()).isEqualTo("REQUIRES_DEPLOYMENT");
        assertThatThrownBy(() -> service.publishDraft(
                "technical contract change", store.draftVersion().revision()))
                .isInstanceOf(TechnicalContractChangeException.class)
                .hasMessageContaining("TECHNICAL_CONTRACT_REQUIRES_DEPLOYMENT")
                .hasMessageContaining("canonicalName");
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-12-12.1");
        assertThat(catalog.catalogVersion()).isEqualTo(store.activeVersion().versionCode());
    }
}
