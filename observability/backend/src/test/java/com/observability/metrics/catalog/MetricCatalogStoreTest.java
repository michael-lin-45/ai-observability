package com.observability.metrics.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.repository.MetricCatalogEntryRepository;
import com.observability.repository.MetricCatalogImportJobRepository;
import com.observability.repository.MetricCatalogVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricCatalogStoreTest {

    @Autowired
    private MetricCatalogVersionRepository versions;

    @Autowired
    private MetricCatalogEntryRepository entries;

    @Autowired
    private MetricCatalogImportJobRepository imports;

    private MetricCatalogStore store;
    private BackendMetricCatalog catalog;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        store = new MetricCatalogStore(
                versions,
                entries,
                imports,
                new ObjectMapper().findAndRegisterModules(),
                catalog,
                Clock.fixed(Instant.parse("2026-09-11T02:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void initializesOneActiveAndOneDraftFromEmbeddedCatalog() {
        store.initializeIfEmpty();

        MetricCatalogStore.VersionSnapshot active = store.activeVersion();
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        assertThat(active.versionCode()).isEqualTo("2026-09-14.4");
        assertThat(active.state()).isEqualTo("ACTIVE");
        assertThat(active.rowCount()).isEqualTo(96);
        assertThat(active.sourceSha256()).hasSize(64);
        assertThat(active.contentSha256()).hasSize(64);
        assertThat(active.contentHashVersion()).isEqualTo(2);
        assertThat(draft.state()).isEqualTo("DRAFT");
        assertThat(draft.rowCount()).isEqualTo(96);
        assertThat(store.listAll(active.id())).hasSize(96);
        assertThat(store.listAll(draft.id())).hasSize(96);
        // BUS-009 is a workbook row without a declared SLO pair, so it must persist no threshold.
        assertThat(store.find(active.id(), "BUS-009"))
                .hasValueSatisfying(document ->
                        assertThat(String.valueOf(document.payload().getOrDefault("warningThreshold", "")))
                                .isIn("", "null"));
        assertThat(store.find(active.id(), "BUS-018"))
                .hasValueSatisfying(document -> {
                    assertThat(document.implementationStatus()).isEqualTo("AVAILABLE");
                    assertThat(document.displayName()).isEqualTo("业务引导办理次数");
                    assertThat(String.valueOf(document.payload().get("status"))).isEqualTo("AVAILABLE");
                });
    }

    @Test
    void initializeRuntimeCatalogDoesNotRewriteYamlStatusesOrInventSlo() {
        store.initializeIfEmpty();
        long entryCount = entries.count();
        String activeHash = store.activeVersion().contentSha256();

        store.initializeRuntimeCatalog();

        assertThat(entries.count()).isEqualTo(entryCount);
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-09-14.4");
        assertThat(store.activeVersion().contentSha256()).isEqualTo(activeHash);
        assertThat(store.find(store.activeVersion().id(), "BUS-018"))
                .hasValueSatisfying(document ->
                        assertThat(document.implementationStatus()).isEqualTo("AVAILABLE"));
        assertThat(store.find(store.activeVersion().id(), "BUS-009"))
                .hasValueSatisfying(document ->
                        assertThat(String.valueOf(document.payload().getOrDefault("warningThreshold", "")))
                                .isIn("", "null"));
    }

    @Test
    void initializationIsIdempotentAndContentHashIgnoresInputOrder() {
        store.initializeIfEmpty();
        String firstHash = store.activeVersion().contentSha256();

        store.initializeIfEmpty();

        assertThat(versions.count()).isEqualTo(2);
        assertThat(entries.count()).isEqualTo(192);
        var reversed = new ArrayList<>(store.listAll(store.activeVersion().id()));
        Collections.reverse(reversed);
        assertThat(store.contentSha256(reversed))
                .isEqualTo(firstHash);
    }

    @Test
    void startupKeepsPersistedActiveWhenEmbeddedCatalogIsNewer() {
        store.initializeIfEmpty();
        MetricCatalogDocument current = store.find(store.draftVersion().id(), "RUN-024").orElseThrow();
        var payload = new LinkedHashMap<>(current.payload());
        payload.put("displayName", "数据库保留的版本名称");
        MetricCatalogDocument changed = new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(),
                "数据库保留的版本名称", payload);
        var documents = new ArrayList<>(store.listAll(store.draftVersion().id()));
        documents.set(documents.indexOf(current), changed);
        store.replaceDraft(documents, store.draftVersion().revision());
        store.publishDraft(store.draftVersion().revision(), "persisted legacy baseline");

        var legacyActive = versions.findByState("ACTIVE").orElseThrow();
        legacyActive.setVersionCode("2026-09-11.9");
        versions.saveAndFlush(legacyActive);
        var legacyDraft = versions.findByState("DRAFT").orElseThrow();
        legacyDraft.setVersionCode("2026-09-11.9-draft");
        versions.saveAndFlush(legacyDraft);
        Long activeId = legacyActive.getId();

        store.initializeRuntimeCatalog();

        assertThat(versions.countByState("ACTIVE")).isEqualTo(1);
        assertThat(versions.countByState("DRAFT")).isEqualTo(1);
        assertThat(store.activeVersion().id()).isEqualTo(activeId);
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-09-11.9");
        assertThat(store.draftVersion().versionCode()).isEqualTo("2026-09-11.9-draft");
        assertThat(store.find(store.activeVersion().id(), "BUS-001"))
                .hasValueSatisfying(document ->
                        assertThat(document.displayName()).isEqualTo("主动转人工次数"));
        assertThat(store.find(store.activeVersion().id(), "RUN-024"))
                .hasValueSatisfying(document ->
                        assertThat(document.displayName()).isEqualTo("数据库保留的版本名称"));
        // 设计 75 DIAG-STATUS-001（RED 锚点）：health headline `status` 必须由**技术状态**推导，
        // 不再等于内容状态。本场景 embedded 2026-09-14.4 > active 2026-09-11.9，两侧仅
        // displayName 不同（不在 TECHNICAL_FIELDS）⇒ 技术 drift = 0；旧实现的 status 取内容
        // 状态 ⇒ EMBEDDED_AHEAD（不可行动的恒亮误报），新契约要求 MATCH。
        assertThat(store.baselineStatus().baselineTechnicalStatus()).isEqualTo("MATCH");
        assertThat(store.baselineStatus().baselineContentStatus()).isEqualTo("EMBEDDED_AHEAD");
        assertThat(store.baselineStatus().status())
                .as("headline metricCatalog.status must follow the technical status (design 75)")
                .isEqualTo("MATCH");
    }

    @Test
    void baselineStatusIsMatchWhenEmbeddedAndActiveContentIsEqual() {
        store.initializeIfEmpty();

        MetricCatalogStore.CatalogBaselineStatus status = store.baselineStatus();

        assertThat(status.status()).isEqualTo("MATCH");
        assertThat(status.embeddedVersion()).isEqualTo(catalog.catalogVersion());
        assertThat(status.activeVersion()).isEqualTo(catalog.catalogVersion());
        assertThat(status.embeddedContentSha256()).hasSize(64);
        assertThat(status.activeContentSha256()).isEqualTo(status.embeddedContentSha256());
        assertThat(status.baselineContentStatus()).isEqualTo("MATCH");
        assertThat(status.baselineTechnicalStatus()).isEqualTo("MATCH");
        assertThat(status.baselineDriftCount()).isZero();
    }

    @Test
    void startupLoadsPersistedActiveWhenItIsNewerThanEmbeddedCatalog() {
        store.initializeIfEmpty();
        MetricCatalogDocument current = store.find(store.draftVersion().id(), "RUN-024").orElseThrow();
        var payload = new LinkedHashMap<>(current.payload());
        payload.put("displayName", "持久化新版本名称");
        MetricCatalogDocument changed = new MetricCatalogDocument(
                current.metricId(), current.dimension(), current.subDimension(), current.dataSource(),
                current.implementationMethod(), current.collection(), current.businessPriority(),
                current.implementationPriority(), current.implementationStatus(),
                "持久化新版本名称", payload);
        var documents = new ArrayList<>(store.listAll(store.draftVersion().id()));
        documents.set(documents.indexOf(current), changed);
        store.replaceDraft(documents, store.draftVersion().revision());
        String persistedVersion = store.publishDraft(
                store.draftVersion().revision(), "newer persisted catalog").active().versionCode();

        store.initializeRuntimeCatalog();

        assertThat(store.activeVersion().versionCode()).isEqualTo(persistedVersion);
        assertThat(store.find(store.activeVersion().id(), "RUN-024"))
                .hasValueSatisfying(document ->
                        assertThat(document.displayName()).isEqualTo("持久化新版本名称"));
        assertThat(store.activeVersion().versionCode()).isEqualTo(catalog.catalogVersion());
    }

    @Test
    void catalogVersionComparisonUsesNumericRevisionSegments() {
        assertThat(MetricCatalogStore.compareCatalogVersions("2026-09-13.10", "2026-09-13.2"))
                .isPositive();
        assertThat(MetricCatalogStore.compareCatalogVersions("2026-09-14.1", "2026-09-13.99"))
                .isPositive();
        assertThat(MetricCatalogStore.compareCatalogVersions("2026-09-13.2", "2026-09-13.2"))
                .isZero();
    }
}
