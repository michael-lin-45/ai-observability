package com.observability.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Idempotent synchronization from published {@link BackendMetricCatalog} SLO definitions
 * to managed {@link AlertRule} rows, while strictly preserving user-created or manually
 * overridden custom rules.
 */
@Slf4j
@Service
public class AlertCatalogSyncService {

    public static final String SOURCE_CATALOG_SYNC = "CATALOG_SYNC";
    public static final String SOURCE_CUSTOM = "CUSTOM";

    private final BackendMetricCatalog catalog;
    private final AlertRuleRepository alertRuleRepository;
    private final AlertEventRepository alertEventRepository;

    public AlertCatalogSyncService(BackendMetricCatalog catalog,
                                   AlertRuleRepository alertRuleRepository,
                                   AlertEventRepository alertEventRepository) {
        this.catalog = catalog;
        this.alertRuleRepository = alertRuleRepository;
        this.alertEventRepository = alertEventRepository;
    }

    public record SyncResult(
            String catalogVersion,
            int totalAlertableMetrics,
            int createdCount,
            int updatedCount,
            int unchangedCount,
            int skippedCustomCount,
            int skippedLockedCount,
            int deactivatedCount,
            List<String> syncedMetricIds,
            boolean dryRun,
            List<SyncChange> items) {
        @JsonProperty("created")
        public int created() { return createdCount; }

        @JsonProperty("updated")
        public int updated() { return updatedCount; }

        @JsonProperty("disabled")
        public int disabled() { return deactivatedCount; }

        @JsonProperty("skippedManual")
        public int skippedManual() { return skippedCustomCount; }

        @JsonProperty("skippedLocked")
        public int skippedLocked() { return skippedLockedCount; }
    }

    public record SyncChange(String metricId, Long ruleId, Action action) {
        public enum Action { CREATE, UPDATE, DISABLE, RESOLVE_OPEN_EVENTS }
    }

    @Transactional
    public SyncResult syncFromCatalog() {
        return catalog.withStablePublication(() -> sync(
                alertRuleRepository.findAllForCatalogSync(), catalog.catalogEnvelope(), false));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SyncResult syncPublication(BackendMetricCatalog.MetricCatalogEnvelope preparedCatalog) {
        return sync(alertRuleRepository.findAllForCatalogSync(), preparedCatalog, false);
    }

    @Transactional(readOnly = true)
    public SyncResult previewFromCatalog() {
        return catalog.withStablePublication(() -> sync(
                alertRuleRepository.findAll(), catalog.catalogEnvelope(), true));
    }

    private SyncResult sync(List<AlertRule> existingRules, BackendMetricCatalog.MetricCatalogEnvelope snapshot,
                            boolean dryRun) {
        List<BackendMetricCatalog.MetricCatalogEntry> entries = snapshot.metrics();

        int skippedLocked = 0;
        Map<String, List<AlertRule>> byCatalogMetricId = new LinkedHashMap<>();
        for (AlertRule rule : existingRules) {
            if (rule.getCatalogMetricId() != null && !rule.getCatalogMetricId().isBlank()) {
                byCatalogMetricId.computeIfAbsent(rule.getCatalogMetricId(), k -> new ArrayList<>())
                        .add(rule);
                if (SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource()) && rule.usesLockedThreshold()) {
                    skippedLocked++;
                }
            }
        }

        int totalAlertable = 0;
        int created = 0;
        int updated = 0;
        int unchanged = 0;
        int skippedCustom = 0;
        int deactivated = 0;
        Set<String> activeCatalogMetricIds = new LinkedHashSet<>();
        List<String> syncedMetricIds = new ArrayList<>();
        List<SyncChange> changes = new ArrayList<>();

        for (BackendMetricCatalog.MetricCatalogEntry entry : entries) {
            CatalogRuleSpec spec = toRuleSpec(entry);
            if (spec == null) {
                continue;
            }
            totalAlertable++;
            activeCatalogMetricIds.add(spec.metricId());

            List<AlertRule> matching = byCatalogMetricId.getOrDefault(spec.metricId(), List.of());
            boolean hasCustomOverride = matching.stream()
                    .anyMatch(rule -> !SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource()));
            if (hasCustomOverride) {
                skippedCustom++;
                continue;
            }

            AlertRule managed = matching.stream()
                    .filter(rule -> SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource()))
                    .findFirst()
                    .orElse(null);

            if (managed == null) {
                changes.add(new SyncChange(spec.metricId(), null, SyncChange.Action.CREATE));
                if (!dryRun) {
                    alertRuleRepository.save(AlertRule.builder()
                            .ruleName(spec.ruleName())
                            .metricId(spec.metricId())
                            .metricName(spec.metricName())
                            .catalogMetricId(spec.metricId())
                            .source(SOURCE_CATALOG_SYNC)
                            .aggregation(spec.aggregation())
                            .window("5m")
                            .threshold(spec.threshold())
                            .operator(spec.operator())
                            .durationSeconds(0)
                            .severity(spec.severity())
                            .enabled(true)
                            .notifyChannels("log-only")
                            .dataSourceStatus("AVAILABLE")
                            .evaluationInterval(30)
                            .version(1)
                            .build());
                }
                created++;
            } else if (managed.usesLockedThreshold()) {
                continue;
            } else if (!matchesCatalogSpec(managed, spec)) {
                changes.add(new SyncChange(spec.metricId(), managed.getId(), SyncChange.Action.UPDATE));
                if (!dryRun) {
                    applyCatalogSpec(managed, spec);
                    managed.setVersion(Math.max(1, managed.getVersion() == null ? 1 : managed.getVersion()) + 1);
                    managed.setBreachStartedAt(null);
                    alertRuleRepository.save(managed);
                }
                updated++;
            } else {
                unchanged++;
            }
            syncedMetricIds.add(spec.metricId());
        }

        Instant disabledAt = Instant.now();
        for (AlertRule rule : existingRules) {
            if (SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource())
                    && !rule.usesLockedThreshold()
                    && rule.getCatalogMetricId() != null
                    && !activeCatalogMetricIds.contains(rule.getCatalogMetricId())) {
                if (Boolean.TRUE.equals(rule.getEnabled()) || !"SLO_INACTIVE".equals(rule.getDataSourceStatus())) {
                    changes.add(new SyncChange(rule.getCatalogMetricId(), rule.getId(), SyncChange.Action.DISABLE));
                    if (!dryRun) {
                        rule.setEnabled(false);
                        rule.setDataSourceStatus("SLO_INACTIVE");
                        rule.setBreachStartedAt(null);
                        alertRuleRepository.save(rule);
                    }
                    deactivated++;
                }
                boolean closesEvents = dryRun
                        ? alertEventRepository.existsByRuleIdAndStatusIn(rule.getId(), List.of("FIRING", "ACKED"))
                        : alertEventRepository.resolveOpenForRule(rule.getId(), disabledAt, AlertEvent.ResolveReason.SLO_DISABLED) > 0;
                if (closesEvents) {
                    changes.add(new SyncChange(rule.getCatalogMetricId(), rule.getId(), SyncChange.Action.RESOLVE_OPEN_EVENTS));
                }
            }
        }

        log.info("[AlertCatalogSync] version={} dryRun={} alertable={} created={} updated={} unchanged={} skippedCustom={} skippedLocked={} deactivated={}",
                snapshot.catalogVersion(), dryRun, totalAlertable, created, updated, unchanged, skippedCustom, skippedLocked, deactivated);

        return new SyncResult(
                snapshot.catalogVersion(),
                totalAlertable,
                created,
                updated,
                unchanged,
                skippedCustom,
                skippedLocked,
                deactivated,
                List.copyOf(syncedMetricIds),
                dryRun,
                List.copyOf(changes));
    }

    static CatalogRuleSpec toRuleSpec(BackendMetricCatalog.MetricCatalogEntry entry) {
        if (entry == null || entry.metricId() == null || entry.metricId().isBlank()) {
            return null;
        }
        if (entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL) {
            return null;
        }
        String rawDirection = entry.direction() == null ? "" : entry.direction().trim();
        if (rawDirection.contains("仅观察") || rawDirection.contains("目标区间")) {
            return null;
        }
        MetricThresholdEvaluator.Direction direction = MetricThresholdEvaluator.resolveDirection(
                rawDirection, entry.thresholdOperator());
        if (direction == MetricThresholdEvaluator.Direction.UNKNOWN) {
            return null;
        }
        Double warning = MetricThresholdEvaluator.parseThresholdNumber(entry.warningThreshold());
        Double risk = MetricThresholdEvaluator.parseThresholdNumber(entry.riskThreshold());
        if (warning == null && risk == null) {
            return null;
        }
        if (entry.targetStatus() == BackendMetricCatalog.TargetStatus.UNSET) {
            return null;
        }
        if (entry.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.NONE) {
            return null;
        }

        double threshold = warning != null ? warning : risk;
        String severity = warning != null ? "WARNING" : "CRITICAL";
        String operator = direction == MetricThresholdEvaluator.Direction.HIGH_BAD ? ">" : "<";
        String aggregation = resolveAggregation(entry);
        String ruleName = truncate(firstNonBlank(entry.displayName(), entry.metricId()), 128);
        String metricName = truncate(firstNonBlank(entry.canonicalName(), entry.metricId()), 128);
        return new CatalogRuleSpec(entry.metricId(), ruleName, metricName, aggregation, threshold, operator, severity);
    }

    private static boolean matchesCatalogSpec(AlertRule existing, CatalogRuleSpec spec) {
        return Objects.equals(existing.getRuleName(), spec.ruleName())
                && Objects.equals(existing.getMetricId(), spec.metricId())
                && Objects.equals(existing.getMetricName(), spec.metricName())
                && Objects.equals(existing.getAggregation(), spec.aggregation())
                && Objects.equals(existing.getThreshold(), spec.threshold())
                && Objects.equals(existing.getOperator(), spec.operator())
                && Objects.equals(existing.getSeverity(), spec.severity())
                && !requiresSourceStatusReset(existing);
    }

    private static void applyCatalogSpec(AlertRule existing, CatalogRuleSpec spec) {
        existing.setRuleName(spec.ruleName());
        existing.setMetricId(spec.metricId());
        existing.setMetricName(spec.metricName());
        existing.setAggregation(spec.aggregation());
        existing.setThreshold(spec.threshold());
        existing.setOperator(spec.operator());
        existing.setSeverity(spec.severity());
        if (requiresSourceStatusReset(existing)) {
            existing.setDataSourceStatus("AVAILABLE");
        }
    }

    private static boolean requiresSourceStatusReset(AlertRule rule) {
        return rule.getDataSourceStatus() == null || "SLO_INACTIVE".equals(rule.getDataSourceStatus());
    }

    private static String resolveAggregation(BackendMetricCatalog.MetricCatalogEntry entry) {
        String agg = entry.aggregation() == null ? "" : entry.aggregation().toUpperCase(Locale.ROOT);
        if (agg.contains("P95") || (entry.percentiles() != null && entry.percentiles().contains(0.95d))) {
            return "P95";
        }
        if (agg.contains("P99")) {
            return "P99";
        }
        if (agg.contains("P50")) {
            return "P50";
        }
        if ("SUM".equals(agg)) {
            return "SUM";
        }
        if ("COUNT".equals(agg)) {
            return "COUNT";
        }
        return "LAST_VALUE";
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String truncate(String value, int maxLen) {
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    record CatalogRuleSpec(
            String metricId,
            String ruleName,
            String metricName,
            String aggregation,
            double threshold,
            String operator,
            String severity) {
    }
}
