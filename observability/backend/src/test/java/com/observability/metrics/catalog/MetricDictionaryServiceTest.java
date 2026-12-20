package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricInstrument;
import com.observability.model.MetricCatalogVersionRecord;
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

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    private BackendMetricCatalog runtimeCatalog;

    @BeforeEach
    void setUp() {
        runtimeCatalog = new BackendMetricCatalog();
        store = new MetricCatalogStore(versions, entries, imports, objectMapper, runtimeCatalog);
        store.initializeIfEmpty();
        service = new MetricDictionaryService(
                store, new MetricCatalogValidator(), facts, alerts, displays, objectMapper, runtimeCatalog);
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
                List.of("D5", "D7"), List.of("回答质量"), List.of("Other", "Demo Event"), List.of("DemoEvent"),
                List.of("HIGH"), List.of("STANDARD"), List.of("WAITING_SOURCE", "WAITING_EXTERNAL"), "测试", 0, 20);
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
        fact.setSystemKey("mbank-demo");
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

    @Test
    void publishesBundledTenStatusPromotionsWithoutRewritingUnrelatedRuntimeFields() throws Exception {
        Set<String> promoted = Set.of(
                "AGT-016", "AGT-017", "AGT-018", "AGT-019", "AGT-020",
                "REL-003", "REL-006", "REL-015", "BUS-019", "QLT-024");
        List<MetricCatalogDocument> shipped = store.shippedBaselineDocuments().stream()
                .filter(row -> promoted.contains(row.metricId()))
                .toList();
        assertThat(shipped).extracting(MetricCatalogDocument::metricId).containsExactlyInAnyOrderElementsOf(promoted);

        long activeId = store.activeVersion().id();
        for (MetricCatalogDocument row : shipped) {
            assertThat(row.implementationStatus()).isEqualTo("AVAILABLE");
            // Emulate a pre-deployment ACTIVE snapshot without changing the captured classpath baseline.
            var stored = entries.findByVersionIdAndMetricId(activeId, row.metricId()).orElseThrow();
            var payload = new LinkedHashMap<>(row.payload());
            payload.put("status", "WAITING_SOURCE");
            stored.setImplementationStatus("WAITING_SOURCE");
            stored.setPayloadJson(objectMapper.writeValueAsString(payload));
            entries.save(stored);
        }
        String retainedMetricId = "RUN-001";
        List<String> retainedTags = List.of("operator_dimension", "agent_id");
        var retained = entries.findByVersionIdAndMetricId(activeId, retainedMetricId).orElseThrow();
        var retainedPayload = new LinkedHashMap<>(store.find(activeId, retainedMetricId).orElseThrow().payload());
        retainedPayload.put("allowedTags", retainedTags);
        retained.setPayloadJson(objectMapper.writeValueAsString(retainedPayload));
        entries.saveAndFlush(retained);

        store.resetDraft(store.draftVersion().revision());
        store.initializeRuntimeCatalog();
        assertThat(runtimeCatalog.describe("AGT-016").status())
                .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
        for (MetricCatalogDocument row : shipped) {
            service.updateDraft(row.metricId(), row, store.draftVersion().revision());
        }
        assertThat(service.validateDraft().valid()).isTrue();

        MetricCatalogReleaseGate.ReleaseCheck check = service.releaseCheck();
        assertThat(check.ready()).isTrue();
        assertThat(check.changes()).hasSize(promoted.size())
                .extracting(MetricCatalogReleaseGate.TechnicalChange::field).containsOnly("status");
        var result = service.publishDraft("Publish the deployed ten-metric contract", store.draftVersion().revision());
        assertThat(result.active().id()).isNotEqualTo(activeId);
        assertThat(store.activeVersion().versionCode()).isEqualTo(result.active().versionCode());
        for (String metricId : promoted) {
            assertThat(runtimeCatalog.describe(metricId).status())
                    .isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
        }
        assertThat(runtimeCatalog.describe(retainedMetricId).allowedTags()).containsExactlyInAnyOrderElementsOf(retainedTags);
        assertThat(store.find(result.active().id(), retainedMetricId).orElseThrow().payload().get("allowedTags"))
                .isEqualTo(retainedTags);
    }

    @Test
    void syncsEmbeddedBaselineToDraftAndPromotesVersionUponPublish() throws Exception {
        String expectedEmbeddedVersion = runtimeCatalog.catalogVersion();
        String expectedEmbeddedSourceSha = runtimeCatalog.sourceSha256();
        downgradeActiveAndDraftToStaleBaseline("2026-10-31.1", "0".repeat(64));

        assertThat(store.baselineStatus().status()).isEqualTo("EMBEDDED_AHEAD");
        assertThat(store.baselineStatus().embeddedVersion()).isEqualTo(expectedEmbeddedVersion);
        assertThat(store.baselineStatus().activeVersion()).isEqualTo("2026-10-31.1");
        assertThat(runtimeCatalog.describe("AGT-016").status())
                .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);

        long draftRevision = store.draftVersion().revision();
        MetricCatalogStore.VersionSnapshot synced = service.syncDraftToBaseline(draftRevision);
        assertThat(synced.sourceType()).isEqualTo("BASELINE_SYNC");
        assertThat(synced.sourceSha256()).isEqualTo(expectedEmbeddedSourceSha);
        assertThat(synced.revision()).isEqualTo(draftRevision + 1);
        assertThat(store.find(synced.id(), "AGT-016").orElseThrow().implementationStatus())
                .isEqualTo("AVAILABLE");
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-10-31.1");
        assertThat(runtimeCatalog.describe("AGT-016").status())
                .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
        assertThat(service.releaseCheck().ready()).isTrue();
        assertThat(store.nextVersionCode()).isEqualTo(expectedEmbeddedVersion);

        MetricDictionaryService.PublishResult published =
                service.publishDraft("Sync from embedded baseline", synced.revision());
        assertThat(published.active().versionCode()).isEqualTo(expectedEmbeddedVersion);
        assertThat(published.active().sourceType()).isEqualTo("BASELINE_SYNC");
        assertThat(published.active().sourceSha256()).isEqualTo(expectedEmbeddedSourceSha);
        assertThat(published.draft().versionCode()).isEqualTo(expectedEmbeddedVersion + "-draft");
        assertThat(published.draft().sourceType()).isEqualTo("MANUAL");
        assertThat(store.baselineStatus().status()).isEqualTo("MATCH");
        assertThat(store.baselineStatus().baselineContentStatus()).isEqualTo("MATCH");
        assertThat(store.baselineStatus().baselineTechnicalStatus()).isEqualTo("MATCH");
        assertThat(runtimeCatalog.catalogVersion()).isEqualTo(expectedEmbeddedVersion);
        assertThat(runtimeCatalog.describe("AGT-016").status())
                .isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
    }

    @Test
    void syncDraftToBaselineRejectsStaleRevisionAndResetRevertsBaselineMetadata() throws Exception {
        String expectedEmbeddedVersion = runtimeCatalog.catalogVersion();
        String staleSha = "0".repeat(64);
        downgradeActiveAndDraftToStaleBaseline("2026-10-31.1", staleSha);

        long revision = store.draftVersion().revision();
        assertThatThrownBy(() -> service.syncDraftToBaseline(revision + 1))
                .isInstanceOf(CatalogRevisionConflictException.class);
        assertThat(store.draftVersion().revision()).isEqualTo(revision);

        MetricCatalogStore.VersionSnapshot synced = service.syncDraftToBaseline(revision);
        assertThat(synced.sourceType()).isEqualTo("BASELINE_SYNC");
        assertThat(store.nextVersionCode()).isEqualTo(expectedEmbeddedVersion);

        MetricCatalogStore.VersionSnapshot reset = service.resetDraft(synced.revision());
        assertThat(reset.sourceType()).isEqualTo("MANUAL");
        assertThat(reset.sourceSha256()).isEqualTo(staleSha);
        assertThat(store.nextVersionCode()).isEqualTo("2026-10-31.2");
    }

    @Test
    void promotesNextVersionPastExistingCollisionWhenPublishingSyncedBaseline() throws Exception {
        String expectedEmbeddedVersion = runtimeCatalog.catalogVersion();
        downgradeActiveAndDraftToStaleBaseline("2026-10-31.1", "0".repeat(64));

        MetricCatalogVersionRecord archivedCollision = new MetricCatalogVersionRecord();
        archivedCollision.setVersionCode(expectedEmbeddedVersion);
        archivedCollision.setState("ARCHIVED");
        archivedCollision.setSourceType("MANUAL");
        archivedCollision.setSourceSha256("1".repeat(64));
        archivedCollision.setContentSha256("2".repeat(64));
        archivedCollision.setRowCount(0);
        archivedCollision.setRevision(0L);
        archivedCollision.setCreatedBy("admin");
        archivedCollision.setCreatedAt(Instant.EPOCH);
        versions.saveAndFlush(archivedCollision);

        MetricCatalogStore.VersionSnapshot synced = service.syncDraftToBaseline(store.draftVersion().revision());
        String nextCode = store.nextVersionCode();
        assertThat(nextCode).isNotEqualTo(expectedEmbeddedVersion);
        assertThat(MetricCatalogStore.compareCatalogVersions(nextCode, expectedEmbeddedVersion))
                .isGreaterThan(0);

        MetricDictionaryService.PublishResult published =
                service.publishDraft("Publish past archived version collision", synced.revision());
        assertThat(published.active().versionCode()).isEqualTo(nextCode);
        assertThat(published.draft().versionCode()).isEqualTo(nextCode + "-draft");
    }

    private void downgradeActiveAndDraftToStaleBaseline(String staleVersionCode, String staleSourceSha)
            throws Exception {
        MetricCatalogVersionRecord activeRecord = versions.findByState("ACTIVE").orElseThrow();
        MetricCatalogVersionRecord draftRecord = versions.findByState("DRAFT").orElseThrow();
        activeRecord.setVersionCode(staleVersionCode);
        activeRecord.setSourceSha256(staleSourceSha);
        draftRecord.setVersionCode(staleVersionCode + "-draft");
        draftRecord.setSourceSha256(staleSourceSha);
        versions.save(activeRecord);
        versions.save(draftRecord);

        for (Long versionId : List.of(activeRecord.getId(), draftRecord.getId())) {
            var stored = entries.findByVersionIdAndMetricId(versionId, "AGT-016").orElseThrow();
            MetricCatalogDocument doc = store.find(versionId, "AGT-016").orElseThrow();
            var payload = new LinkedHashMap<>(doc.payload());
            payload.put("status", "WAITING_SOURCE");
            stored.setImplementationStatus("WAITING_SOURCE");
            stored.setPayloadJson(objectMapper.writeValueAsString(payload));
            entries.save(stored);
        }
        entries.flush();
        versions.flush();
        store.initializeRuntimeCatalog();
    }

    private static MetricCatalogDocument copy(
            MetricCatalogDocument source, String metricId, String status) {
        return new MetricCatalogDocument(
                metricId, source.dimension(), source.subDimension(), source.dataSource(),
                source.collection(), source.businessPriority(), source.implementationPriority(),
                status, source.displayName(), source.payload());
    }
}
