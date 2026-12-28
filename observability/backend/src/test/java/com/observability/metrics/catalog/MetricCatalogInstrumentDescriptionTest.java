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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * D-1 defect B probe: does the bootstrap path (classpath YAML → DB entries) actually
 * persist {@code instrumentDescription} into every entry payload?
 *
 * <p>If this is green, a DB that reports {@code instrumentDescription} missing is a
 * <em>stale persisted database</em> or a non-bootstrap import path, not a code defect in
 * {@code MetricCatalogStore.initializeIfEmpty()}.
 */
@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricCatalogInstrumentDescriptionTest {

    @Autowired private MetricCatalogVersionRepository versions;
    @Autowired private MetricCatalogEntryRepository entries;
    @Autowired private MetricCatalogImportJobRepository imports;

    private MetricCatalogStore store;

    @BeforeEach
    void setUp() {
        store = new MetricCatalogStore(
                versions, entries, imports,
                new ObjectMapper().findAndRegisterModules(),
                new BackendMetricCatalog());
    }

    @Test
    void bootstrapPersistsInstrumentDescriptionInEveryEntryPayload() {
        store.initializeIfEmpty();

        List<MetricCatalogDocument> active = store.listAll(store.activeVersion().id());
        assertThat(active).hasSize(101);

        List<String> missing = active.stream()
                .filter(document -> !hasText(document.payload().get("instrumentDescription")))
                .map(MetricCatalogDocument::metricId)
                .sorted()
                .toList();

        assertThat(missing)
                .as("every bootstrapped entry must carry a non-blank instrumentDescription")
                .isEmpty();
    }

    private static boolean hasText(Object value) {
        return value != null && !String.valueOf(value).isBlank();
    }
}
