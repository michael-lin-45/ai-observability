package com.observability.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.model.AlertRule.ThresholdTier;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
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
    private static final String SLO_INACTIVE = "SLO_INACTIVE";
    private static final List<String> OPEN_STATUSES = List.of("FIRING", "ACKED");
    private static final ObjectMapper REVISION_MAPPER = new ObjectMapper();

    private final BackendMetricCatalog catalog;
    private final AlertRuleRepository alertRuleRepository;
    private final AlertEventRepository alertEventRepository;
    private TransactionOperations manualTransactions = TransactionOperations.withoutTransaction();

    public AlertCatalogSyncService(BackendMetricCatalog catalog,
                                   AlertRuleRepository alertRuleRepository,
                                   AlertEventRepository alertEventRepository) {
        this.catalog = catalog;
        this.alertRuleRepository = alertRuleRepository;
        this.alertEventRepository = alertEventRepository;
    }

    @Autowired
    void configureManualTransactions(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        manualTransactions = template;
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
            List<SyncChange> items,
            String previewRevision) {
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

    public static final class PreviewConflict extends RuntimeException {
        public PreviewConflict() {
            super("Alert catalog sync requires a current preview");
        }
    }

    public SyncResult syncFromCatalog(String previewRevision) {
        if (previewRevision == null || !previewRevision.matches("[0-9a-f]{64}")) {
            throw new PreviewConflict();
        }
        return catalog.withExclusivePublication(() -> manualTransactions.execute(transaction -> {
            var snapshot = catalog.catalogEnvelope();
            var rules = alertRuleRepository.findAllForCatalogSync();
            var preview = sync(rules, snapshot, true);
            if (!previewRevision.equals(revision(snapshot, rules, preview))) {
                throw new PreviewConflict();
            }
            return sync(rules, snapshot, false);
        }));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public SyncResult syncPublication(BackendMetricCatalog.MetricCatalogEnvelope preparedCatalog) {
        return sync(alertRuleRepository.findAllForCatalogSync(), preparedCatalog, false);
    }

    public SyncResult previewFromCatalog() {
        return catalog.withExclusivePublication(() -> manualTransactions.execute(transaction -> {
            var snapshot = catalog.catalogEnvelope();
            var rules = alertRuleRepository.findAllForCatalogSync();
            var preview = sync(rules, snapshot, true);
            return new SyncResult(preview.catalogVersion(), preview.totalAlertableMetrics(), preview.createdCount(),
                    preview.updatedCount(), preview.unchangedCount(), preview.skippedCustomCount(),
                    preview.skippedLockedCount(), preview.deactivatedCount(), preview.syncedMetricIds(), true,
                    preview.items(), revision(snapshot, rules, preview));
        }));
    }

    private String revision(BackendMetricCatalog.MetricCatalogEnvelope snapshot, List<AlertRule> rules, SyncResult preview) {
        // Include stored configuration and affected event identities. Evaluation timestamps and observed values
        // can advance without invalidating a preview that still describes the same change.
        var configurations = rules.stream().sorted(Comparator.comparing(AlertRule::getId)).map(rule -> Arrays.asList(
                rule.getId(), rule.getVersion(), rule.getSource(), rule.getRuleName(), rule.getMetricId(),
                rule.getMetricName(), rule.getCatalogMetricId(), rule.getCatalogVersion(), rule.getThresholdTier(),
                rule.getSyncMode(), rule.getCatalogOperatorAtLock(), rule.getEnabled(), rule.getThreshold(),
                rule.getOperator(), rule.getSeverity(), rule.getScopeJson(), rule.getAggregation(), rule.getWindow(),
                rule.getDurationSeconds(), rule.getNotifyChannels(), rule.getLabelsJson(), rule.getEvaluationInterval())).toList();
        var openEventIds = preview.items().stream().filter(change -> change.action() == SyncChange.Action.RESOLVE_OPEN_EVENTS)
                .map(change -> alertEventRepository.findByRuleIdAndStatusInOrderByTriggeredAtDesc(change.ruleId(), OPEN_STATUSES)
                        .stream().map(AlertEvent::getId).sorted().toList()).toList();
        var input = Arrays.asList(snapshot.catalogVersion(), snapshot.sourceSha256(), snapshot.contentSha256(),
                configurations, preview.items(), openEventIds);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(REVISION_MAPPER.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException | JsonProcessingException exception) {
            throw new IllegalStateException("Cannot identify alert catalog sync preview", exception);
        }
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
        Set<Long> activeManagedRuleIds = new LinkedHashSet<>();
        Set<String> syncedMetricIds = new LinkedHashSet<>();
        List<SyncChange> changes = new ArrayList<>();
        String catalogVersion = snapshot.catalogVersion();

        for (BackendMetricCatalog.MetricCatalogEntry entry : entries) {
            CatalogRuleSpec defaultSpec = toRuleSpec(entry, null);
            if (defaultSpec == null) {
                continue;
            }
            totalAlertable++;
            List<AlertRule> matching = byCatalogMetricId.getOrDefault(defaultSpec.metricId(), List.of());
            if (matching.stream().anyMatch(rule -> !isManaged(rule))) {
                matching.stream().filter(AlertCatalogSyncService::isManaged)
                        .map(AlertRule::getId).forEach(activeManagedRuleIds::add);
                skippedCustom++;
                continue;
            }

            if (matching.isEmpty()) {
                changes.add(new SyncChange(defaultSpec.metricId(), null, SyncChange.Action.CREATE));
                if (!dryRun) {
                    alertRuleRepository.save(createRule(defaultSpec, catalogVersion));
                }
                created++;
                syncedMetricIds.add(defaultSpec.metricId());
                continue;
            }

            for (AlertRule managed : matching) {
                if (managed.usesLockedThreshold()) {
                    continue;
                }
                CatalogRuleSpec spec = toRuleSpec(entry, managed.catalogThresholdTier());
                if (spec == null) {
                    continue;
                }
                activeManagedRuleIds.add(managed.getId());
                boolean semanticChange = changesEvaluation(managed, spec);
                boolean configurationChange = semanticChange || changesRuleDetails(managed, spec);
                if (configurationChange) {
                    changes.add(new SyncChange(spec.metricId(), managed.getId(), SyncChange.Action.UPDATE));
                    updated++;
                } else {
                    unchanged++;
                }
                if (!dryRun && (configurationChange || needsCatalogMetadata(managed, spec.tier(), catalogVersion))) {
                    applyCatalogSpec(managed, spec, catalogVersion, semanticChange);
                    alertRuleRepository.save(managed);
                }
                syncedMetricIds.add(spec.metricId());
            }
        }

        Instant disabledAt = Instant.now();
        for (AlertRule rule : existingRules) {
            if (!isManaged(rule) || rule.usesLockedThreshold() || rule.getCatalogMetricId() == null
                    || activeManagedRuleIds.contains(rule.getId())) {
                continue;
            }
            boolean wasEnabled = Boolean.TRUE.equals(rule.getEnabled());
            boolean deactivating = wasEnabled || !SLO_INACTIVE.equals(rule.getDataSourceStatus());
            if (deactivating) {
                changes.add(new SyncChange(rule.getCatalogMetricId(), rule.getId(), SyncChange.Action.DISABLE));
                deactivated++;
            }
            ThresholdTier tier = rule.catalogThresholdTier();
            if (!dryRun && (deactivating || needsCatalogMetadata(rule, tier, catalogVersion))) {
                rule.setEnabled(false);
                rule.setDataSourceStatus(SLO_INACTIVE);
                rule.setThresholdTier(tier);
                rule.setCatalogVersion(catalogVersion);
                if (wasEnabled) {
                    rule.resetEvaluationForRuleChange();
                }
                alertRuleRepository.save(rule);
            }
            boolean closesEvents = dryRun
                    ? alertEventRepository.existsByRuleIdAndStatusIn(rule.getId(), OPEN_STATUSES)
                    : alertEventRepository.resolveOpenForRule(rule.getId(), disabledAt, AlertEvent.ResolveReason.SLO_DISABLED) > 0;
            if (closesEvents) {
                changes.add(new SyncChange(rule.getCatalogMetricId(), rule.getId(), SyncChange.Action.RESOLVE_OPEN_EVENTS));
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
                List.copyOf(changes),
                null);
    }

    private static boolean isManaged(AlertRule rule) {
        return SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource());
    }

    static boolean hasSynchronizedCatalogVersion(AlertRule rule) {
        return isManaged(rule) && rule.getCatalogVersion() != null && !rule.getCatalogVersion().isBlank();
    }

    static CatalogRuleSpec toRuleSpec(BackendMetricCatalog.MetricCatalogEntry entry, ThresholdTier requestedTier) {
        if (entry == null || entry.metricId() == null || entry.metricId().isBlank()
                || entry.status() == BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL
                || entry.targetStatus() != BackendMetricCatalog.TargetStatus.ACTIVE
                || entry.thresholdOperator() == null
                || entry.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.NONE) {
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
        Double warning = finiteThreshold(entry.warningThreshold());
        Double risk = finiteThreshold(entry.riskThreshold());
        ThresholdTier tier = requestedTier;
        if (tier == null) {
            tier = risk != null ? ThresholdTier.RISK : ThresholdTier.WARNING;
        }
        Double threshold = tier == ThresholdTier.RISK ? risk : warning;
        if (threshold == null) {
            return null;
        }
        String operator = switch (direction) {
            case HIGH_BAD -> entry.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.LT ? ">=" : ">";
            case LOW_BAD -> entry.thresholdOperator() == BackendMetricCatalog.ThresholdOperator.GT ? "<=" : "<";
            case UNKNOWN -> throw new IllegalArgumentException("Unknown SLO direction");
        };
        return new CatalogRuleSpec(entry.metricId(),
                truncate(firstNonBlank(entry.displayName(), entry.metricId()), 128),
                truncate(firstNonBlank(entry.canonicalName(), entry.metricId()), 128),
                resolveAggregation(entry), threshold, operator, tier);
    }

    private static Double finiteThreshold(String value) {
        Double threshold = MetricThresholdEvaluator.parseThresholdNumber(value);
        return threshold != null && Double.isFinite(threshold) ? threshold : null;
    }

    private static AlertRule createRule(CatalogRuleSpec spec, String catalogVersion) {
        return AlertRule.builder()
                .ruleName(spec.ruleName())
                .metricId(spec.metricId())
                .metricName(spec.metricName())
                .catalogMetricId(spec.metricId())
                .source(SOURCE_CATALOG_SYNC)
                .thresholdTier(spec.tier())
                .catalogVersion(catalogVersion)
                .aggregation(spec.aggregation())
                .window("5m")
                .threshold(spec.threshold())
                .operator(spec.operator())
                .durationSeconds(0)
                .severity(spec.tier().severity())
                .enabled(true)
                .notifyChannels("log-only")
                .dataSourceStatus("AVAILABLE")
                .evaluationInterval(30)
                .version(1)
                .build();
    }

    private static boolean changesEvaluation(AlertRule rule, CatalogRuleSpec spec) {
        return !Objects.equals(rule.getMetricId(), spec.metricId())
                || !spec.aggregation().equalsIgnoreCase(rule.getAggregation())
                || !Objects.equals(rule.getThreshold(), spec.threshold())
                || !Objects.equals(comparisonSymbol(rule.getOperator()), spec.operator())
                || !spec.tier().severity().equalsIgnoreCase(rule.getSeverity())
                || SLO_INACTIVE.equals(rule.getDataSourceStatus());
    }

    private static String comparisonSymbol(String operator) {
        if (operator == null) {
            return null;
        }
        return switch (operator.trim().toUpperCase(Locale.ROOT)) {
            case "GT" -> ">";
            case "GTE" -> ">=";
            case "LT" -> "<";
            case "LTE" -> "<=";
            default -> operator.trim();
        };
    }

    private static boolean changesRuleDetails(AlertRule rule, CatalogRuleSpec spec) {
        return !Objects.equals(rule.getRuleName(), spec.ruleName())
                || !Objects.equals(rule.getMetricName(), spec.metricName())
                || rule.getDataSourceStatus() == null;
    }

    private static boolean needsCatalogMetadata(AlertRule rule, ThresholdTier tier, String catalogVersion) {
        return rule.getThresholdTier() != tier || !Objects.equals(rule.getCatalogVersion(), catalogVersion);
    }

    private static void applyCatalogSpec(AlertRule rule, CatalogRuleSpec spec, String catalogVersion,
                                         boolean semanticChange) {
        rule.setRuleName(spec.ruleName());
        rule.setMetricId(spec.metricId());
        rule.setMetricName(spec.metricName());
        rule.setAggregation(spec.aggregation());
        rule.setThreshold(spec.threshold());
        rule.setOperator(spec.operator());
        rule.setSeverity(spec.tier().severity());
        rule.setThresholdTier(spec.tier());
        rule.setCatalogVersion(catalogVersion);
        if (SLO_INACTIVE.equals(rule.getDataSourceStatus())) {
            rule.setEnabled(true);
            rule.setDataSourceStatus("AVAILABLE");
        } else if (rule.getDataSourceStatus() == null) {
            rule.setDataSourceStatus("AVAILABLE");
        }
        if (semanticChange) {
            rule.resetEvaluationForRuleChange();
        }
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
            ThresholdTier tier) {
    }
}
