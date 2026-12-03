package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class AlertCatalogSyncServiceTest {

    @Autowired
    private AlertRuleRepository ruleRepository;

    @Autowired
    private AlertEventRepository eventRepository;

    @Autowired
    private EntityManager entityManager;

    private BackendMetricCatalog catalog;
    private AlertCatalogSyncService syncService;
    private AlertService alertService;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        syncService = new AlertCatalogSyncService(catalog, ruleRepository, eventRepository);
        alertService = new AlertService(ruleRepository, eventRepository, catalog, new MetricThresholdEvaluator());
    }

    @Test
    void syncFromCatalogCreatesManagedRulesIdempotentlyAndExcludesExternalOrObservationMetrics() {
        AlertCatalogSyncService.SyncResult first = syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision());

        assertThat(first.totalAlertableMetrics()).isGreaterThanOrEqualTo(14);
        assertThat(first.createdCount()).isEqualTo(first.totalAlertableMetrics());
        assertThat(first.updatedCount()).isZero();
        assertThat(first.skippedCustomCount()).isZero();

        List<AlertRule> rules = ruleRepository.findAll();
        assertThat(rules).isNotEmpty();
        assertThat(rules).allSatisfy(rule -> {
            assertThat(rule.getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CATALOG_SYNC);
            assertThat(rule.getCatalogMetricId()).isEqualTo(rule.getMetricId());
            assertThat(rule.getCatalogVersion()).isEqualTo(first.catalogVersion());
            assertThat(rule.getThresholdTier()).isNotNull();
        });

        // ↓越低越好 uses >, ↑越高越好 uses <
        AlertRule run003 = rules.stream()
                .filter(r -> "RUN-003".equals(r.getCatalogMetricId()))
                .findFirst()
                .orElseThrow();
        assertThat(run003.getOperator()).isEqualTo(">");
        assertThat(run003.getThreshold()).isEqualTo(10000.0);
        assertThat(run003.getAggregation()).isEqualTo("P95");
        assertThat(run003.getSeverity()).isEqualTo("CRITICAL");
        assertThat(run003.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);

        AlertRule agt002 = rules.stream()
                .filter(r -> "AGT-002".equals(r.getCatalogMetricId()))
                .findFirst()
                .orElseThrow();
        assertThat(agt002.getOperator()).isEqualTo("<");
        assertThat(agt002.getThreshold()).isEqualTo(0.95);

        // WAITING_EXTERNAL (GOV-008 / QLT-020), observation-only (BUS-018 / REL-016), and target-range (RUN-017) must be excluded
        assertThat(rules).extracting(AlertRule::getMetricId)
                .doesNotContain("GOV-008", "GOV-010", "QLT-020", "BUS-018", "REL-016", "RUN-017", "BUS-009");

        // Second sync must be strictly idempotent
        AlertCatalogSyncService.SyncResult second = syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision());
        assertThat(second.createdCount()).isZero();
        assertThat(second.updatedCount()).isZero();
        assertThat(second.unchangedCount()).isEqualTo(first.totalAlertableMetrics());
        assertThat(ruleRepository.count()).isEqualTo(first.createdCount());
    }

    @Test
    void syncNeverOverwritesCustomRulesOrManuallyEditedCatalogRules() {
        AlertRule custom = alertService.createRule(AlertRule.builder()
                .ruleName("用户自定义延迟规则")
                .metricId("RUN-003")
                .operator(">")
                .threshold(1234.0)
                .severity("CRITICAL")
                .notifyChannels("dingtalk")
                .build());
        assertThat(custom.getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CUSTOM);

        syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision());

        // User-created custom rule remains untouched
        AlertRule reloadedCustom = ruleRepository.findById(custom.getId()).orElseThrow();
        assertThat(reloadedCustom.getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CUSTOM);
        assertThat(reloadedCustom.getThreshold()).isEqualTo(1234.0);
        assertThat(reloadedCustom.getRuleName()).isEqualTo("用户自定义延迟规则");

        // Now manually edit the catalog-synced rule for RUN-001 -> switches to CUSTOM override
        AlertRule syncedRun001 = ruleRepository.findByCatalogMetricId("RUN-001").stream()
                .findFirst()
                .orElseThrow();
        AlertRule edited = alertService.updateRule(syncedRun001.getId(), AlertRule.builder()
                .ruleName("手工调优 RUN-001")
                .threshold(4200.0)
                .operator(">")
                .build());
        assertThat(edited.getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CUSTOM);
        assertThat(edited.getCatalogMetricId()).isEqualTo("RUN-001");
        assertThat(edited.getThresholdTier()).isNull();
        assertThat(edited.getCatalogVersion()).isNull();

        // Next sync skips the manually overridden RUN-001 rule without overwriting or duplicating it
        AlertCatalogSyncService.SyncResult resync = syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision());
        assertThat(resync.skippedCustomCount()).isEqualTo(1);
        assertThat(resync.createdCount()).isZero();

        List<AlertRule> run001Rules = ruleRepository.findByCatalogMetricId("RUN-001");
        assertThat(run001Rules).hasSize(1);
        assertThat(run001Rules.get(0).getRuleName()).isEqualTo("手工调优 RUN-001");
        assertThat(run001Rules.get(0).getThreshold()).isEqualTo(4200.0);
        assertThat(run001Rules.get(0).getSource()).isEqualTo(AlertCatalogSyncService.SOURCE_CUSTOM);
    }

    @Test
    void inactiveCatalogRuleClosesOpenEventsAcrossSystemsOnceAndPreservesOtherEvents() {
        AlertRule managed = ruleRepository.save(AlertRule.builder()
                .ruleName("Previously active SLO").catalogMetricId("BUS-009").enabled(true)
                .source(AlertCatalogSyncService.SOURCE_CATALOG_SYNC).dataSourceStatus("AVAILABLE").build());
        AlertRule custom = ruleRepository.save(AlertRule.builder()
                .ruleName("Custom threshold").catalogMetricId("BUS-009").enabled(true)
                .source(AlertCatalogSyncService.SOURCE_CUSTOM).dataSourceStatus("AVAILABLE").build());
        Instant historicalClose = Instant.parse("2026-11-29T00:00:00Z");
        long firing = eventRepository.save(AlertEvent.builder().ruleId(managed.getId())
                .systemKey("mbank-demo").status("FIRING").build()).getId();
        long acknowledged = eventRepository.save(AlertEvent.builder().ruleId(managed.getId())
                .systemKey("mobile-bank-jiuwen-java").status("ACKED").build()).getId();
        long previouslyResolved = eventRepository.save(AlertEvent.builder().ruleId(managed.getId())
                .systemKey("mbank-demo").status("RESOLVED").resolvedAt(historicalClose)
                .resolveReason(AlertEvent.ResolveReason.MANUAL_RESOLVED).build()).getId();
        long customFiring = eventRepository.save(AlertEvent.builder().ruleId(custom.getId())
                .systemKey("mbank-demo").status("FIRING").build()).getId();

        var preview = syncService.previewFromCatalog();
        assertThat(preview.dryRun()).isTrue();
        assertThat(preview.deactivatedCount()).isEqualTo(1);
        assertThat(preview.items()).contains(
                new AlertCatalogSyncService.SyncChange("BUS-009", managed.getId(), AlertCatalogSyncService.SyncChange.Action.DISABLE),
                new AlertCatalogSyncService.SyncChange("BUS-009", managed.getId(), AlertCatalogSyncService.SyncChange.Action.RESOLVE_OPEN_EVENTS));
        entityManager.flush();
        entityManager.clear();
        assertThat(ruleRepository.findById(managed.getId()).orElseThrow().getEnabled()).isTrue();
        assertThat(eventRepository.findById(firing).orElseThrow().getStatus()).isEqualTo("FIRING");
        assertThat(eventRepository.findById(acknowledged).orElseThrow().getStatus()).isEqualTo("ACKED");

        assertThat(syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision()).deactivatedCount()).isEqualTo(1);
        entityManager.clear();
        assertThat(ruleRepository.findById(managed.getId()).orElseThrow())
                .satisfies(rule -> {
                    assertThat(rule.getEnabled()).isFalse();
                    assertThat(rule.getDataSourceStatus()).isEqualTo("SLO_INACTIVE");
                });
        assertThat(ruleRepository.findById(custom.getId()).orElseThrow().getEnabled()).isTrue();
        assertThat(eventRepository.findAllById(List.of(firing, acknowledged))).allSatisfy(event -> {
            assertThat(event.getStatus()).isEqualTo("RESOLVED");
            assertThat(event.getResolveReason()).isEqualTo(AlertEvent.ResolveReason.SLO_DISABLED);
            assertThat(event.getResolvedAt()).isNotNull();
        });
        Instant firstClose = eventRepository.findById(firing).orElseThrow().getResolvedAt();

        assertThat(syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision()).deactivatedCount()).isZero();
        entityManager.clear();
        assertThat(eventRepository.findById(firing).orElseThrow().getResolvedAt()).isEqualTo(firstClose);
        assertThat(eventRepository.findById(previouslyResolved).orElseThrow()).satisfies(event -> {
            assertThat(event.getResolveReason()).isEqualTo(AlertEvent.ResolveReason.MANUAL_RESOLVED);
            assertThat(event.getResolvedAt()).isEqualTo(historicalClose);
        });
        assertThat(eventRepository.findById(customFiring).orElseThrow().getStatus()).isEqualTo("FIRING");
    }

    @Test
    void warningOnlyRuleRetainsItsTierAndRiskRuleWaitsForItsOwnThreshold() throws Exception {
        var complete = catalog.listCatalog().stream().filter(item -> item.metricId().equals("QLT-011"))
                .findFirst().orElseThrow();
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode changed = mapper.valueToTree(complete);
        changed.put("riskThreshold", "");
        var warningOnly = mapper.treeToValue(changed, BackendMetricCatalog.MetricCatalogEntry.class);

        syncService.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope("warning-only", "", "", List.of(warningOnly)));
        AlertRule warning = ruleRepository.findByCatalogMetricId("QLT-011").get(0);
        assertThat(alertService.getRule(warning.getId())).satisfies(rule -> {
            assertThat(rule.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.WARNING);
            assertThat(rule.getThreshold()).isEqualTo(0.05);
            assertThat(rule.getSeverity()).isEqualTo("WARNING");
        });
        int warningVersion = warning.getVersion();
        warning.setSeverity("warning");
        warning.setAggregation("last_value");
        warning.setOperator("GT");
        ruleRepository.saveAndFlush(warning);

        AlertRule risk = ruleRepository.saveAndFlush(AlertRule.builder()
                .ruleName(warning.getRuleName()).metricName(warning.getMetricName())
                .metricId("QLT-011").catalogMetricId("QLT-011").source(AlertCatalogSyncService.SOURCE_CATALOG_SYNC)
                .thresholdTier(AlertRule.ThresholdTier.RISK).catalogVersion("prior-full")
                .threshold(0.08).operator(">").severity("CRITICAL").build());
        long eventId = eventRepository.saveAndFlush(AlertEvent.builder()
                .ruleId(risk.getId()).systemKey("mbank-demo").status("FIRING").build()).getId();
        var withoutRisk = syncService.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope(
                "warning-only-next", "", "", List.of(warningOnly)));
        assertThat(withoutRisk.deactivatedCount()).isOne();
        entityManager.clear();
        AlertRule disabled = ruleRepository.findById(risk.getId()).orElseThrow();
        assertThat(disabled.getEnabled()).isFalse();
        assertThat(disabled.getThreshold()).isEqualTo(0.08);
        assertThat(disabled.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);
        assertThat(disabled.getCatalogVersion()).isEqualTo("warning-only-next");
        assertThat(disabled.getVersion()).isEqualTo(2);
        assertThat(eventRepository.findById(eventId).orElseThrow().getResolveReason())
                .isEqualTo(AlertEvent.ResolveReason.SLO_DISABLED);

        syncService.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope("restored", "", "", List.of(complete)));
        entityManager.flush();
        entityManager.clear();
        assertThat(ruleRepository.findById(warning.getId()).orElseThrow()).satisfies(rule -> {
            assertThat(rule.getVersion()).isEqualTo(warningVersion);
            assertThat(rule.getThreshold()).isEqualTo(0.05);
            assertThat(rule.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.WARNING);
            assertThat(rule.getCatalogVersion()).isEqualTo("restored");
        });
        assertThat(ruleRepository.findById(risk.getId()).orElseThrow()).satisfies(rule -> {
            assertThat(rule.getEnabled()).isTrue();
            assertThat(rule.getThreshold()).isEqualTo(0.08);
            assertThat(rule.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);
            assertThat(rule.getVersion()).isEqualTo(3);
            assertThat(rule.getCatalogVersion()).isEqualTo("restored");
        });
    }

    @Test
    void lockedCatalogRulesKeepTheirOwnThresholdAndActiveEventsAcrossSync() {
        syncService.syncFromCatalog(syncService.previewFromCatalog().previewRevision());
        AlertRule active = ruleRepository.findByCatalogMetricId("QLT-023").stream().findFirst().orElseThrow();
        active.setThreshold(0.60);
        alertService.updateSyncMode(active.getId(), AlertRule.SyncMode.LOCKED);
        AlertRule inactive = ruleRepository.save(AlertRule.builder().ruleName("Locked historical SLO")
                .source(AlertCatalogSyncService.SOURCE_CATALOG_SYNC).catalogMetricId("BUS-009").metricId("BUS-009")
                .threshold(0.8).operator("<").enabled(true).syncMode(AlertRule.SyncMode.LOCKED).build());
        long event = eventRepository.save(AlertEvent.builder().ruleId(inactive.getId()).status("FIRING")
                .systemKey("mbank-demo").build()).getId();
        long version = active.getVersion();

        assertThat(syncService.previewFromCatalog().skippedLockedCount()).isEqualTo(2);
        var untouched = syncService.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope(
                "2026-12-02.2", "", "", catalog.listCatalog()));
        assertThat(untouched.skippedLockedCount()).isEqualTo(2);
        entityManager.flush();
        entityManager.clear();
        assertThat(alertService.getRule(active.getId())).satisfies(rule -> {
            assertThat(rule.getThreshold()).isEqualTo(0.60);
            assertThat(rule.getThresholdTier()).isEqualTo(AlertRule.ThresholdTier.RISK);
            assertThat(rule.getCatalogVersion()).isEqualTo(catalog.catalogEnvelope().catalogVersion());
            assertThat(rule.getVersion()).isEqualTo((int) version);
            assertThat(rule.isCatalogDrift()).isTrue();
        });
        assertThat(alertService.getRule(inactive.getId())).satisfies(rule -> {
            assertThat(rule.getEnabled()).isTrue();
            assertThat(rule.getThresholdTier()).isNull();
            assertThat(rule.getCatalogVersion()).isNull();
            assertThat(rule.isCatalogDrift()).isTrue();
        });
        assertThat(eventRepository.findById(event).orElseThrow().getStatus()).isEqualTo("FIRING");
    }
}
