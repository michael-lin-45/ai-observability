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

    @BeforeEach
    void setUp() {
        store = new MetricCatalogStore(
                versions,
                entries,
                imports,
                new ObjectMapper().findAndRegisterModules(),
                new BackendMetricCatalog(),
                Clock.fixed(Instant.parse("2026-09-11T02:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void initializesOneActiveAndOneDraftFromEmbeddedCatalog() {
        store.initializeIfEmpty();

        MetricCatalogStore.VersionSnapshot active = store.activeVersion();
        MetricCatalogStore.VersionSnapshot draft = store.draftVersion();
        assertThat(active.versionCode()).isEqualTo("2026-09-12.1");
        assertThat(active.state()).isEqualTo("ACTIVE");
        assertThat(active.rowCount()).isEqualTo(95);
        assertThat(active.sourceSha256()).hasSize(64);
        assertThat(active.contentSha256()).hasSize(64);
        assertThat(draft.state()).isEqualTo("DRAFT");
        assertThat(draft.rowCount()).isEqualTo(95);
        assertThat(store.listAll(active.id())).hasSize(95);
        assertThat(store.listAll(draft.id())).hasSize(95);
        assertThat(store.find(active.id(), "RUN-003"))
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
        assertThat(store.activeVersion().versionCode()).isEqualTo("2026-09-12.1");
        assertThat(store.activeVersion().contentSha256()).isEqualTo(activeHash);
        assertThat(store.find(store.activeVersion().id(), "BUS-018"))
                .hasValueSatisfying(document ->
                        assertThat(document.implementationStatus()).isEqualTo("AVAILABLE"));
        assertThat(store.find(store.activeVersion().id(), "RUN-003"))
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
        assertThat(entries.count()).isEqualTo(190);
        var reversed = new ArrayList<>(store.listAll(store.activeVersion().id()));
        Collections.reverse(reversed);
        assertThat(store.contentSha256(reversed))
                .isEqualTo(firstHash);
    }
}
