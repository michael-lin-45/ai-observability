package com.observability.service;

import com.observability.dto.AlertRuleSystemStateView;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.CatalogAlertThresholds;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.AlertRuleSystemStateRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 告警服务 — 规则 CRUD + 事件查询
 */
@Slf4j
@Service
public class AlertService {

    private final AlertRuleRepository alertRuleRepository;
    private final AlertEventRepository alertEventRepository;
    private final BackendMetricCatalog catalog;
    private final MetricThresholdEvaluator thresholdEvaluator;
    private TransactionOperations configurationWrites = TransactionOperations.withoutTransaction();
    @Autowired
    private AlertRuleSystemStateRepository alertRuleSystemStateRepository;

    public AlertService(AlertRuleRepository alertRuleRepository,
                        AlertEventRepository alertEventRepository,
                        BackendMetricCatalog catalog,
                        MetricThresholdEvaluator thresholdEvaluator) {
        this.alertRuleRepository = alertRuleRepository;
        this.alertEventRepository = alertEventRepository;
        this.catalog = catalog;
        this.thresholdEvaluator = thresholdEvaluator;
    }

    @Autowired
    void configureConfigurationWrites(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        configurationWrites = template;
    }

    private <T> T writeAlongsideStablePublication(Supplier<T> write) {
        return catalog.withStablePublication(() -> configurationWrites.execute(transaction -> write.get()));
    }

    // ==================== 规则 CRUD ====================

    /** 获取所有告警规则 */
    public List<AlertRule> listRules() {
        return catalog.withStablePublication(() ->
                alertRuleRepository.findAll().stream().map(this::overlayCatalogThreshold).toList());
    }

    public Map<Long, List<AlertRuleSystemStateView>> listSystemStates(List<Long> ruleIds,
                                                                    List<String> readableSystemKeys) {
        if (ruleIds.isEmpty() || readableSystemKeys.isEmpty()) {
            return Map.of();
        }
        return alertRuleSystemStateRepository.findAssignedViews(ruleIds, readableSystemKeys).stream()
                .collect(Collectors.groupingBy(AlertRuleSystemStateView::ruleId));
    }

    /** 获取单条规则 */
    public AlertRule getRule(Long id) {
        return catalog.withStablePublication(() ->
                alertRuleRepository.findById(id).map(this::overlayCatalogThreshold).orElse(null));
    }

    /** 创建规则 */
    public AlertRule createRule(AlertRule rule) {
        return writeAlongsideStablePublication(() -> createConfiguration(rule));
    }

    private AlertRule createConfiguration(AlertRule rule) {
        if (rule.getEnabled() == null) rule.setEnabled(true);
        if (rule.getSeverity() == null || rule.getSeverity().isBlank()) rule.setSeverity("WARNING");
        if (rule.getAggregation() == null || rule.getAggregation().isBlank()) rule.setAggregation("LAST_VALUE");
        if (rule.getWindow() == null || rule.getWindow().isBlank()) rule.setWindow("5m");
        if (rule.getDurationSeconds() == null) rule.setDurationSeconds(0);
        if (rule.getVersion() == null) rule.setVersion(1);
        rule.setSource(AlertCatalogSyncService.SOURCE_CUSTOM);
        rule.setSyncMode(AlertRule.SyncMode.AUTO);
        rule.setCatalogOperatorAtLock(null);
        rule.setThresholdTier(null);
        rule.setCatalogVersion(null);
        if (rule.getThreshold() == null || rule.getOperator() == null || rule.getOperator().isBlank()) {
            bindCatalogThreshold(rule, rule.getSeverity());
        } else if (rule.getDataSourceStatus() == null || rule.getDataSourceStatus().isBlank()) {
            rule.setDataSourceStatus("AVAILABLE");
        }
        log.info("[Alert] Creating rule: {}", rule.getRuleName());
        return overlayCatalogThreshold(alertRuleRepository.save(rule));
    }

    /** 更新规则 */
    public AlertRule updateRule(Long id, AlertRule update) {
        return writeAlongsideStablePublication(() -> updateConfiguration(id, update));
    }

    private AlertRule updateConfiguration(Long id, AlertRule update) {
        AlertRule existing = alertRuleRepository.findForConfigurationUpdate(id).orElse(null);
        if (existing == null) return null;

        if (update.getRuleName() != null) existing.setRuleName(update.getRuleName());
        if (update.getMetricName() != null) existing.setMetricName(update.getMetricName());
        if (update.getMetricId() != null) existing.setMetricId(update.getMetricId());
        if (update.getScopeJson() != null) existing.setScopeJson(update.getScopeJson());
        if (update.getAggregation() != null) existing.setAggregation(update.getAggregation());
        if (update.getWindow() != null) existing.setWindow(update.getWindow());
        if (update.getThreshold() != null) existing.setThreshold(update.getThreshold());
        if (update.getOperator() != null && !update.getOperator().isBlank()) existing.setOperator(update.getOperator());
        if (update.getDurationSeconds() != null) existing.setDurationSeconds(update.getDurationSeconds());
        if (update.getSeverity() != null) existing.setSeverity(update.getSeverity());
        if (update.getEnabled() != null) existing.setEnabled(update.getEnabled());
        if (update.getNotifyChannels() != null) existing.setNotifyChannels(update.getNotifyChannels());
        if (update.getLabelsJson() != null) existing.setLabelsJson(update.getLabelsJson());
        if (update.getEvaluationInterval() != null) existing.setEvaluationInterval(update.getEvaluationInterval());
        existing.setSource(AlertCatalogSyncService.SOURCE_CUSTOM);
        existing.setSyncMode(AlertRule.SyncMode.AUTO);
        existing.setCatalogOperatorAtLock(null);
        existing.setThresholdTier(null);
        existing.setCatalogVersion(null);
        existing.resetEvaluationForRuleChange();
        if (existing.getThreshold() == null || existing.getOperator() == null || existing.getOperator().isBlank()) {
            bindCatalogThreshold(existing, existing.getSeverity());
        } else if (existing.getDataSourceStatus() == null || "SLO_INACTIVE".equals(existing.getDataSourceStatus())) {
            existing.setDataSourceStatus("AVAILABLE");
        }

        log.info("[Alert] Updating rule id={}: {}", id, existing.getRuleName());
        return overlayCatalogThreshold(alertRuleRepository.save(existing));
    }

    public AlertRule updateSyncMode(Long id, AlertRule.SyncMode mode) {
        return writeAlongsideStablePublication(() -> updateSyncModeFromPublishedCatalog(id, mode));
    }

    private AlertRule updateSyncModeFromPublishedCatalog(Long id, AlertRule.SyncMode mode) {
        AlertRule rule = alertRuleRepository.findForConfigurationUpdate(id).orElse(null);
        if (rule == null) {
            return null;
        }
        if (mode == null || !AlertCatalogSyncService.SOURCE_CATALOG_SYNC.equalsIgnoreCase(rule.getSource())) {
            throw new IllegalArgumentException("A sync mode is required for a catalog-managed rule");
        }
        if (mode == AlertRule.SyncMode.LOCKED && !hasOwnComparison(rule)) {
            throw new IllegalArgumentException("The rule needs a stored threshold and operator before locking");
        }
        if (rule.getSyncMode() != mode) {
            rule.setSyncMode(mode);
            var entry = mode == AlertRule.SyncMode.LOCKED ? catalogEntry(rule) : null;
            rule.setCatalogOperatorAtLock(catalogOperator(entry));
            rule.resetEvaluationForRuleChange();
        }
        AlertRule view = new AlertRule();
        BeanUtils.copyProperties(rule, view);
        return overlayCatalogThreshold(view);
    }

    /** 获取单条事件 */
    public AlertEvent getEvent(Long id) {
        return alertEventRepository.findById(id).orElse(null);
    }

    /** 首次确认时同时保存状态与回执。重复确认只读回已有回执。 */
    @Transactional
    public AlertEvent ackEvent(Long id, String systemKey, String actor, String note) {
        String normalizedNote = note == null || note.isBlank() ? null : note.strip();
        if (normalizedNote != null && normalizedNote.length() > 512) {
            AlertEvent existing = alertEventRepository.findByIdAndSystemKey(id, systemKey).orElse(null);
            if (existing != null && "FIRING".equalsIgnoreCase(existing.getStatus())) {
                throw new IllegalArgumentException("Acknowledgment note is limited to 512 characters");
            }
            return existing;
        }
        if (alertEventRepository.acknowledgeFiring(id, systemKey, actor, Instant.now(), normalizedNote) > 0) {
            log.info("[Alert] Event id={} acknowledged", id);
        }
        return alertEventRepository.findByIdAndSystemKey(id, systemKey).orElse(null);
    }

    /** 手动解决告警事件（状态机 FIRING/ACKED → RESOLVED） */
    public AlertEvent resolveEvent(Long id) {
        return writeAlongsideStablePublication(() -> {
            if (alertEventRepository.resolveUnresolved(id, Instant.now(), AlertEvent.ResolveReason.MANUAL_RESOLVED) > 0) {
                log.info("[Alert] Event id={} resolved", id);
            }
            return getEvent(id);
        });
    }

    /** 删除规则 */
    public boolean deleteRule(Long id) {
        return writeAlongsideStablePublication(() -> {
            if (!alertRuleRepository.existsById(id)) return false;
            alertRuleRepository.deleteById(id);
            log.info("[Alert] Deleted rule id={}", id);
            return true;
        });
    }

    // ==================== 事件查询 ====================

    /**
     * 查询告警事件（按已授权系统范围分页 + 筛选）
     */
    public Map<String, Object> listEvents(Collection<String> systemKeys, Long ruleId, String status,
                                          Instant from, Instant to, int page, int size) {
        if (systemKeys == null || systemKeys.isEmpty()) {
            return Map.of(
                    "content", List.of(),
                    "totalElements", 0L,
                    "totalPages", 0,
                    "number", Math.max(0, page)
            );
        }
        if (from == null) from = Instant.now().minusSeconds(86400);
        if (to == null) to = Instant.now();
        if (size <= 0) size = 20;
        if (size > 200) size = 200;
        if (page < 0) page = 0;

        PageRequest pageable = PageRequest.of(page, size);
        String normalizedStatus = (status == null || status.isBlank()) ? null : status.trim();
        Page<AlertEvent> result = alertEventRepository.findScopedEvents(
                systemKeys, ruleId, normalizedStatus, from, to, pageable);

        List<Map<String, Object>> content = result.getContent().stream()
                .map(this::toEventVO)
                .toList();

        return Map.of(
                "content", content,
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "number", page
        );
    }

    /**
     * 查询告警事件（分页 + 筛选）
     */
    public Map<String, Object> listEvents(Long ruleId, String status, Instant from, Instant to,
                                           int page, int size) {
        if (from == null) from = Instant.now().minusSeconds(86400);
        if (to == null) to = Instant.now();
        if (size <= 0) size = 20;
        if (size > 200) size = 200;
        if (page < 0) page = 0;

        PageRequest pageable = PageRequest.of(page, size);
        Page<AlertEvent> result;

        if (ruleId != null) {
            result = alertEventRepository.findByRuleIdAndTimeRange(ruleId, from, to, pageable);
        } else {
            result = alertEventRepository.findByTimeRange(from, to, pageable);
        }

        // 内存筛选 status（H2 处理多条件较复杂）
        List<Map<String, Object>> content = new ArrayList<>();
        for (AlertEvent event : result.getContent()) {
            if (status != null && !status.isBlank() && !status.equals(event.getStatus())) {
                continue;
            }
            content.add(toEventVO(event));
        }

        return Map.of(
                "content", content,
                "totalElements", result.getTotalElements(),
                "totalPages", result.getTotalPages(),
                "number", page
        );
    }

    public Map<String, Object> toEventVO(AlertEvent event) {
        Map<String, Object> vo = new LinkedHashMap<>();
        vo.put("id", event.getId());
        vo.put("ruleId", event.getRuleId());
        vo.put("ruleName", event.getRuleName());
        vo.put("systemKey", event.getSystemKey());
        vo.put("fingerprint", event.getFingerprint());
        vo.put("metricId", event.getMetricId());
        vo.put("ruleVersion", event.getRuleVersion());
        vo.put("severity", event.getSeverity());
        vo.put("status", event.getStatus());
        vo.put("firedAt", event.getTriggeredAt() != null ? event.getTriggeredAt().toString() : null);
        vo.put("ackBy", event.getAckBy());
        vo.put("ackAt", event.getAckAt() != null ? event.getAckAt().toString() : null);
        vo.put("ackNote", event.getAckNote());
        vo.put("resolvedAt", event.getResolvedAt() != null ? event.getResolvedAt().toString() : null);
        vo.put("resolveReason", event.getResolveReason() != null ? event.getResolveReason().name() : null);
        vo.put("message", event.getMessage());
        vo.put("observedValue", event.getObservedValue());
        vo.put("threshold", event.getThreshold());
        vo.put("sampleSize", event.getSampleSize());
        vo.put("evidenceWindowStart", event.getEvidenceWindowStart() != null
                ? event.getEvidenceWindowStart().toString() : null);
        vo.put("evidenceWindowEnd", event.getEvidenceWindowEnd() != null
                ? event.getEvidenceWindowEnd().toString() : null);
        vo.put("sourceStatus", event.getSourceStatus());
        vo.put("source", event.getEvidenceSource());
        // T-B DDL 增强字段透出
        vo.put("notifiedChannels", event.getNotifiedChannels());
        vo.put("notifyResult", event.getNotifyResult());
        vo.put("suppressionCount", event.getSuppressionCount());
        return vo;
    }

    private AlertRule overlayCatalogThreshold(AlertRule rule) {
        if (rule.usesLockedThreshold()) {
            var entry = catalogEntry(rule);
            var spec = AlertCatalogSyncService.toRuleSpec(entry, rule.catalogThresholdTier());
            String lockedOperator = rule.getCatalogOperatorAtLock();
            rule.setCatalogDrift(spec == null || !Objects.equals(rule.getThreshold(), spec.threshold())
                    || !CatalogAlertThresholds.sameDirection(rule.getOperator(), spec.operator())
                    || (lockedOperator != null && !lockedOperator.equals(catalogOperator(entry))));
            return rule;
        }
        if (AlertCatalogSyncService.hasSynchronizedCatalogVersion(rule)
                || (AlertCatalogSyncService.SOURCE_CUSTOM.equalsIgnoreCase(rule.getSource())
                && hasOwnComparison(rule))) {
            return rule;
        }
        bindCatalogThreshold(rule, rule.getSeverity());
        return rule;
    }

    private BackendMetricCatalog.MetricCatalogEntry catalogEntry(AlertRule rule) {
        return catalog.listCatalog().stream()
                .filter(entry -> entry.metricId().equals(rule.getCatalogMetricId()))
                .findFirst().orElse(null);
    }

    private static String catalogOperator(BackendMetricCatalog.MetricCatalogEntry entry) {
        return entry == null || entry.thresholdOperator() == null ? null : entry.thresholdOperator().name();
    }

    private static boolean hasOwnComparison(AlertRule rule) {
        return rule.getThreshold() != null && rule.getOperator() != null && !rule.getOperator().isBlank();
    }

    private void bindCatalogThreshold(AlertRule rule, String severity) {
        CatalogAlertThresholds.Bound bound = CatalogAlertThresholds.bind(
                catalog, thresholdEvaluator, rule.getMetricId(), severity);
        if (!bound.active()) {
            rule.setDataSourceStatus("SLO_INACTIVE");
            return;
        }
        rule.setThreshold(bound.threshold());
        rule.setOperator(bound.operator());
        if (rule.getDataSourceStatus() == null || "SLO_INACTIVE".equals(rule.getDataSourceStatus())) {
            rule.setDataSourceStatus("AVAILABLE");
        }
    }
}
