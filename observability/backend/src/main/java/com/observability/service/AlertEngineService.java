package com.observability.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.alert.AlertLifecycleStateMachine;
import com.observability.alert.AlertRuleDefinition;
import com.observability.alert.RuleEvaluationPort;
import com.observability.alert.RuleEvaluationResult;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.CatalogAlertThresholds;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 告警引擎（T-B，必做·新开发）。
 *
 * <p>每 30s 对全部启用规则求值一次（@Scheduled(fixedRate=30_000)）：
 * <ul>
 *   <li>从数据源采集指标当前值，回写规则 {@code currentValue}/{@code lastEvaluatedAt}；</li>
 *   <li>命中阈值 → 触发 FIRING 事件并经 LogNotifier 记录分发（不真实外发）；</li>
 *   <li>抑制：同一规则 5 分钟内已通知过 → 记 SUPPRESSED 事件（suppressionCount+1），不重复通知；</li>
 *   <li>未命中且存在未关闭事件 → 将该事件置 RESOLVED（状态机 FIRING/ACKED → RESOLVED）；</li>
 *   <li>人工确认：通过 POST /api/v1/alerts/events/{id}/ack 将事件置 ACKED。</li>
 * </ul>
 *
 * <p>通知严格遵循主理人决策 3：仅 LogNotifier 落地，绝不发生真实钉钉/飞书 HTTP 请求。
 */
@Slf4j
@Service
public class AlertEngineService {

    private final AlertRuleRepository ruleRepo;
    private final AlertEventRepository eventRepo;
    private final AlertNotifyService notifyService;
    private final StringRedisTemplate redis;
    private final RedisMetricsService metrics;
    private final ObservabilityRedisKeys redisKeys;
    private final BackendMetricCatalog catalog;
    private final MetricThresholdEvaluator thresholdEvaluator;
    private final AlertLifecycleStateMachine lifecycle = new AlertLifecycleStateMachine();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private RuleEvaluationPort prometheusEvaluationPort;
    private RuleEvaluationPort sqlEvaluationPort;
    private String evaluationSource = "prometheus";

    /** 抑制窗口（秒），与详细设计 §3.2② 一致 */
    private static final long SUPPRESS_TTL_SECONDS = 300;
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };

    public AlertEngineService(AlertRuleRepository ruleRepo,
                              AlertEventRepository eventRepo,
                              AlertNotifyService notifyService,
                              StringRedisTemplate redis,
                              RedisMetricsService metrics,
                              ObservabilityRedisKeys redisKeys,
                              BackendMetricCatalog catalog,
                              MetricThresholdEvaluator thresholdEvaluator) {
        this.ruleRepo = ruleRepo;
        this.eventRepo = eventRepo;
        this.notifyService = notifyService;
        this.redis = redis;
        this.metrics = metrics;
        this.redisKeys = redisKeys;
        this.catalog = catalog;
        this.thresholdEvaluator = thresholdEvaluator;
    }

    @Autowired
    void configureRuleEvaluationPorts(
            @Qualifier("prometheusRuleEvaluationAdapter") RuleEvaluationPort prometheusEvaluationPort,
            @Qualifier("sqlRuleEvaluationAdapter") RuleEvaluationPort sqlEvaluationPort,
            @Value("${observability.alerts.evaluation-source:${observability.metrics.query-source:prometheus}}")
            String evaluationSource) {
        this.prometheusEvaluationPort = prometheusEvaluationPort;
        this.sqlEvaluationPort = sqlEvaluationPort;
        this.evaluationSource = evaluationSource;
    }

    public void evaluateRules() {
        List<AlertRule> rules = ruleRepo.findByEnabledTrue();
        Instant now = Instant.now();
        for (AlertRule rule : rules) {
            try {
                evaluateOne(rule, now);
            } catch (RuntimeException e) {
                log.warn("[Alert] Rule evaluation failed ruleId={} type={}",
                        rule.getId(), e.getClass().getSimpleName());
            }
        }
    }

    private void evaluateOne(AlertRule entity, Instant now) {
        String metricId = firstNonBlank(entity.getMetricId(), legacyMetricId(entity.getMetricName()));
        CatalogAlertThresholds.Bound bound = CatalogAlertThresholds.bind(
                catalog, thresholdEvaluator, metricId, entity.getSeverity());
        if (!bound.active()) {
            entity.setMetricId(metricId);
            entity.setDataSourceStatus("SLO_INACTIVE");
            entity.setLastEvaluatedAt(now);
            ruleRepo.save(entity);
            return;
        }
        entity.setMetricId(metricId);
        entity.setThreshold(bound.threshold());
        entity.setOperator(bound.operator());
        AlertRuleDefinition rule = toDefinition(entity);
        RuleEvaluationResult evaluation = evaluate(rule, entity, now);
        List<AlertEvent> open = eventRepo.findByRuleIdAndStatusInOrderByTriggeredAtDesc(
                entity.getId(), List.of("FIRING", "ACKED"));
        AlertEvent openEvent = open == null || open.isEmpty() ? null : open.get(0);
        AlertLifecycleStateMachine.State previous = new AlertLifecycleStateMachine.State(
                entity.getBreachStartedAt(), openEvent != null,
                openEvent == null ? null : openEvent.getFingerprint());
        AlertLifecycleStateMachine.Transition transition =
                lifecycle.decide(rule, evaluation, previous, now);

        entity.setCurrentValue(evaluation.value());
        entity.setLastEvaluatedAt(now);
        entity.setDataSourceStatus(evaluation.status().name());
        entity.setBreachStartedAt(transition.state().breachStartedAt());
        ruleRepo.save(entity);

        switch (transition.action()) {
            case FIRE -> handleFiring(entity, rule, evaluation, transition.fingerprint(), now);
            case RESOLVE -> handleRecovery(entity, openEvent, now);
            case HOLD, NONE, NO_DATA -> { }
        }
    }

    private RuleEvaluationResult evaluate(
            AlertRuleDefinition rule,
            AlertRule entity,
            Instant now) {
        RuleEvaluationPort port = "sql".equalsIgnoreCase(evaluationSource)
                ? sqlEvaluationPort : prometheusEvaluationPort;
        if (port != null) {
            return port.evaluate(rule, now);
        }
        return evaluateLegacy(entity, rule, now);
    }

    /** Compatibility fallback for old DEMO tests; ambiguous legacy error_rate is unavailable. */
    private RuleEvaluationResult evaluateLegacy(
            AlertRule entity,
            AlertRuleDefinition rule,
            Instant now) {
        String metricName = entity.getMetricName() == null
                ? "" : entity.getMetricName().toLowerCase();
        Double value = null;
        if (metricName.contains("request_count") || metricName.contains("request.count")) {
            value = (double) metrics.getRequestCount("6h");
        } else if (metricName.contains("latency") && metricName.contains("p95")) {
            value = metrics.getLatencyStats("6h").get("p95");
        } else if (metricName.contains("ttft") && metricName.contains("p95")) {
            Long ttft = metrics.getTTFTStats("1m").get("p95");
            value = ttft == null ? null : ttft.doubleValue();
        }
        MetricDataStatus status = value == null
                ? MetricDataStatus.UNAVAILABLE : MetricDataStatus.FRESH;
        return new RuleEvaluationResult(
                rule.metricId(), value, value == null ? 0 : 1, status,
                now.minus(Duration.ofMinutes(5)), now,
                value == null ? null : now, "legacy-redis");
    }

    private void handleFiring(
            AlertRule entity,
            AlertRuleDefinition rule,
            RuleEvaluationResult evaluation,
            String fingerprint,
            Instant now) {
        if (fingerprint == null || eventRepo.existsByFingerprint(fingerprint)) {
            return;
        }
        AlertEvent event = AlertEvent.builder()
                .ruleId(entity.getId())
                .ruleName(entity.getRuleName())
                .fingerprint(fingerprint)
                .metricId(rule.metricId())
                .ruleVersion(entity.getVersion())
                .severity(rule.severity().name())
                .status("FIRING")
                .triggeredAt(now)
                .message(buildMessage(entity, evaluation.value()))
                .observedValue(evaluation.value())
                .sampleSize(evaluation.sampleSize())
                .evidenceWindowStart(evaluation.windowStart())
                .evidenceWindowEnd(evaluation.windowEnd())
                .sourceStatus(evaluation.status().name())
                .evidenceSource(evaluation.source())
                .build();
        try {
            eventRepo.saveAndFlush(event);
        } catch (DataIntegrityViolationException duplicate) {
            return;
        }

        String suppressKey = redisKeys.key("alerts", "suppress", String.valueOf(entity.getId()));
        boolean suppressed = hasSuppression(suppressKey);
        if (suppressed) {
            event.setNotifiedChannels(entity.getNotifyChannels());
            event.setNotifyResult("SUPPRESSED:within " + SUPPRESS_TTL_SECONDS + "s window");
        } else {
            notifyService.notify(entity, event);
        }
        eventRepo.save(event);
        setSuppression(suppressKey);
        log.info("[Alert] FIRING ruleId={} fingerprint={}", entity.getId(), fingerprint);
    }

    private void handleRecovery(AlertRule rule, AlertEvent openEvent, Instant now) {
        if (openEvent == null || "RESOLVED".equals(openEvent.getStatus())) {
            return;
        }
        openEvent.setStatus("RESOLVED");
        openEvent.setResolvedAt(now);
        eventRepo.save(openEvent);
        log.info("[Alert] RESOLVED ruleId={} fingerprint={}", rule.getId(), openEvent.getFingerprint());
    }

    private AlertRuleDefinition toDefinition(AlertRule entity) {
        String metricId = firstNonBlank(entity.getMetricId(), legacyMetricId(entity.getMetricName()));
        return new AlertRuleDefinition(
                entity.getId() == null ? entity.getRuleName() : String.valueOf(entity.getId()),
                metricId,
                readMap(entity.getScopeJson()),
                enumValue(AlertRuleDefinition.Aggregation.class, entity.getAggregation(),
                        AlertRuleDefinition.Aggregation.LAST_VALUE),
                comparator(entity.getOperator()),
                entity.getThreshold() == null ? 0.0 : entity.getThreshold(),
                firstNonBlank(entity.getWindow(), "5m"),
                Duration.ofSeconds(Math.max(0,
                        entity.getDurationSeconds() == null ? 0 : entity.getDurationSeconds())),
                enumValue(AlertRuleDefinition.Severity.class, entity.getSeverity(),
                        AlertRuleDefinition.Severity.WARNING),
                readMap(entity.getLabelsJson()),
                firstNonBlank(entity.getNotifyChannels(), "log-only"),
                firstNonBlank(entity.getDataSourceStatus(), "AVAILABLE"),
                Boolean.TRUE.equals(entity.getEnabled()),
                "v" + Math.max(1, entity.getVersion() == null ? 1 : entity.getVersion()));
    }

    private Map<String, String> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return Map.copyOf(objectMapper.readValue(json, STRING_MAP));
        } catch (Exception malformed) {
            throw new IllegalArgumentException("alert dimension JSON is invalid");
        }
    }

    private static AlertRuleDefinition.Comparator comparator(String value) {
        return switch (value == null ? ">" : value.toUpperCase()) {
            case ">", "GT" -> AlertRuleDefinition.Comparator.GT;
            case ">=", "GTE" -> AlertRuleDefinition.Comparator.GTE;
            case "<", "LT" -> AlertRuleDefinition.Comparator.LT;
            case "<=", "LTE" -> AlertRuleDefinition.Comparator.LTE;
            case "==", "EQ" -> AlertRuleDefinition.Comparator.EQ;
            default -> throw new IllegalArgumentException("unsupported alert comparator");
        };
    }

    private static <T extends Enum<T>> T enumValue(
            Class<T> type,
            String value,
            T fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value.toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    private static String legacyMetricId(String metricName) {
        String value = metricName == null ? "" : metricName.toLowerCase();
        if (value.contains("request_count") || value.contains("request.count")) return "REL-016";
        if (value.contains("error_rate") || value.contains("model.call.error.rate")) return "REL-018";
        if (value.contains("ttft") || value.contains("time_to_first_chunk")) return "RUN-004";
        if (value.contains("latency") || value.contains("turn.client.duration")) return "RUN-001";
        if (value.contains("unsatisfied") || value.contains("feedback.csat")) return "BUS-015";
        throw new IllegalArgumentException("legacy rule has no governed metric ID mapping");
    }

    private static String firstNonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private boolean hasSuppression(String key) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key));
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void setSuppression(String key) {
        try {
            ValueOperations<String, String> values = redis.opsForValue();
            if (values != null) {
                values.set(key, "1", SUPPRESS_TTL_SECONDS, TimeUnit.SECONDS);
            }
        } catch (RuntimeException unavailable) {
            log.debug("[Alert] Redis suppression cache unavailable");
        }
    }

    private String buildMessage(AlertRule rule, double value) {
        return String.format("[%s] %s %s %.2f (current=%.2f)",
                rule.getSeverity(), rule.getRuleName(), rule.getOperator(), rule.getThreshold(), value);
    }
}
