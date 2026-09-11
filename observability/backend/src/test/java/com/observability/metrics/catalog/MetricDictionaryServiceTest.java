package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricInstrument;
import com.observability.model.MetricFact;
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
import java.util.Map;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricDictionaryServiceTest {

    @Autowired MetricCatalogVersionRepository versions;
    @Autowired MetricCatalogEntryRepository entries;
    @Autowired MetricCatalogImportJobRepository imports;
    @Autowired MetricFactRepository facts;
    @Autowired AlertRuleRepository alerts;
    @Autowired DisplayConfigRepository displays;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MetricCatalogStore store;
    private MetricDictionaryService service;

    @BeforeEach
    void setUp() {
        store = new MetricCatalogStore(
                versions, entries, imports, objectMapper, new BackendMetricCatalog());
        store.initializeIfEmpty();
        service = new MetricDictionaryService(
                store, new MetricCatalogValidator(), facts, alerts, displays, objectMapper);
    }

    @Test
    void createsWaitingSourceByDefaultAndSupportsCombinedFilters() {
        long revision = store.draftVersion().revision();
        MetricCatalogDocument source = store.listAll(store.draftVersion().id()).get(0);
        Map<String, Object> payload = new LinkedHashMap<>(source.payload());
        payload.put("metricId", "TST-001");
        payload.put("canonicalMetricId", "TST-001");
        payload.put("canonicalName", "demo.test.metric");
        payload.put("dependencyOwner", "demo-team");
        payload.put("missingContract", "producer contract pending");
        MetricCatalogDocument incoming = new MetricCatalogDocument(
                "TST-001", "D5", "回答质量", "Demo Event", "DemoEvent",
                "HIGH", "STANDARD", "", "测试指标", payload);

        MetricCatalogDocument created = service.createDraft(incoming, revision);

        assertThat(created.implementationStatus()).isEqualTo("WAITING_SOURCE");
        assertThat(store.draftVersion().revision()).isEqualTo(revision + 1);
        CatalogEntryQuery query = new CatalogEntryQuery(
                "D5", "回答质量", "Demo Event", "DemoEvent",
                "HIGH", "STANDARD", "WAITING_SOURCE", "测试", 0, 20);
        assertThat(service.listDraft(query).items())
                .extracting(MetricCatalogDocument::metricId)
                .containsExactly("TST-001");
    }

    @Test
    void rejectsMetricIdMutationAndStaleRevisionWithoutChangingDraft() {
        MetricCatalogDocument run024 = service.getDraft("RUN-024");
        long revision = store.draftVersion().revision();
        MetricCatalogDocument changedId = copy(run024, "RUN-999", run024.implementationStatus());

        assertThatThrownBy(() -> service.updateDraft("RUN-024", changedId, revision))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("metricId is immutable");
        assertThatThrownBy(() -> service.updateDraft("RUN-024", run024, revision + 1))
                .isInstanceOf(CatalogRevisionConflictException.class);
        assertThat(store.draftVersion().revision()).isEqualTo(revision);
    }

    @Test
    void blocksDeletionWhenMetricFactsReferenceTheStableId() {
        MetricFact fact = new MetricFact();
        fact.setMetricId("RUN-024");
        fact.setFingerprint("catalog-delete-test");
        fact.setCanonicalName("ai.run.token.avg");
        fact.setWindowStart(Instant.parse("2026-09-11T00:00:00Z"));
        fact.setWindowEnd(Instant.parse("2026-09-11T00:05:00Z"));
        fact.setAggWindow("5m");
        fact.setInstrument(MetricInstrument.DERIVED);
        fact.setTemporality(MetricAggregationTemporality.GAUGE);
        fact.setSource("test");
        fact.setStatus(MetricDataStatus.FRESH);
        fact.setObservedAt(Instant.parse("2026-09-11T00:05:00Z"));
        fact.setIngestedAt(Instant.parse("2026-09-11T00:05:01Z"));
        facts.save(fact);

        assertThatThrownBy(() -> service.deleteDraft(
                "RUN-024", store.draftVersion().revision()))
                .isInstanceOf(CatalogValidationException.class)
                .hasMessageContaining("metric_fact");
    }

    private static MetricCatalogDocument copy(
            MetricCatalogDocument source, String metricId, String status) {
        return new MetricCatalogDocument(
                metricId, source.dimension(), source.subDimension(), source.dataSource(),
                source.collection(), source.businessPriority(), source.implementationPriority(),
                status, source.displayName(), source.payload());
    }
}
