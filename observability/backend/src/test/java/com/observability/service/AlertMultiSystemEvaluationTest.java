package com.observability.service;

import com.observability.alert.RuleEvaluationPort;
import com.observability.alert.RuleEvaluationResult;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class AlertMultiSystemEvaluationTest {

    @Autowired
    private AlertRuleRepository ruleRepository;

    @Autowired
    private AlertEventRepository eventRepository;

    private BackendMetricCatalog catalog;
    private AlertEngineService engine;
    private AlertService alertService;
    private AtomicBoolean jiuwenBreaching;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        jiuwenBreaching = new AtomicBoolean(true);

        SystemDirectory directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(
                        new RegisteredSystem("mobile-bank-jiuwen-java", "jiuwen-v1", Set.of("wf-bank"), "prod", "ACTIVE"),
                        new RegisteredSystem("credit-mall-lc", "langchain-v1", Set.of("credit-lc"), "prod", "ACTIVE")
                );
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };

        RuleEvaluationPort port = new RuleEvaluationPort() {
            @Override
            public RuleEvaluationResult evaluate(com.observability.alert.AlertRuleDefinition rule, Instant at) {
                throw new UnsupportedOperationException("System-scoped evaluate must be used");
            }

            @Override
            public RuleEvaluationResult evaluate(com.observability.alert.AlertRuleDefinition rule, String systemKey, Instant at) {
                double val;
                if ("RUN-003".equals(rule.metricId())) {
                    val = "mobile-bank-jiuwen-java".equals(systemKey)
                            ? (jiuwenBreaching.get() ? 6500.0 : 2200.0)
                            : 1200.0;
                } else {
                    val = 100.0;
                }
                return new RuleEvaluationResult(
                        rule.metricId(), val, 10L, MetricDataStatus.FRESH,
                        at.minusSeconds(300), at, at, "sql");
            }
        };

        AlertNotifyService notifier = new LogNotifier();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisMetricsService legacyMetrics = mock(RedisMetricsService.class);
        engine = new AlertEngineService(
                ruleRepository, eventRepository, notifier, redis, legacyMetrics,
                new ObservabilityRedisKeys("test:obs"), catalog, new MetricThresholdEvaluator());
        engine.configureSystemDirectory(directory);
        engine.configureRuleEvaluationPorts(port, port, "sql");
        alertService = new AlertService(ruleRepository, eventRepository, catalog, new MetricThresholdEvaluator());
    }

    @Test
    void evaluatesAllRegisteredSystemsWritesAttributedEventAndResolvesOnRecovery() {
        AlertRule rule = ruleRepository.save(AlertRule.builder()
                .ruleName("服务端返回首个可见内容耗时")
                .metricId("RUN-003")
                .catalogMetricId("RUN-003")
                .source(AlertCatalogSyncService.SOURCE_CATALOG_SYNC)
                .aggregation("P95")
                .window("5m")
                .operator(">")
                .threshold(5000.0)
                .durationSeconds(0)
                .severity("WARNING")
                .enabled(true)
                .notifyChannels("log-only")
                .dataSourceStatus("AVAILABLE")
                .version(1)
                .build());

        AlertEngineService.EvaluationSummary firstRun = engine.evaluateRulesNow();
        assertThat(firstRun.evaluatedRules()).isEqualTo(1);
        assertThat(firstRun.evaluatedSystems()).isEqualTo(2);
        assertThat(firstRun.firedEvents()).isEqualTo(1);
        assertThat(firstRun.resolvedEvents()).isZero();

        List<AlertEvent> events = eventRepository.findAll();
        assertThat(events).hasSize(1);
        AlertEvent fired = events.get(0);
        assertThat(fired.getRuleId()).isEqualTo(rule.getId());
        assertThat(fired.getSystemKey()).isEqualTo("mobile-bank-jiuwen-java");
        assertThat(fired.getMetricId()).isEqualTo("RUN-003");
        assertThat(fired.getObservedValue()).isEqualTo(6500.0);
        assertThat(fired.getThreshold()).isEqualTo(5000.0);
        assertThat(fired.getSeverity()).isEqualTo("WARNING");
        assertThat(fired.getStatus()).isEqualTo("FIRING");

        // Scoped query only exposes events for the authorized systemKey
        Map<String, Object> lcEvents = alertService.listEvents(List.of("credit-mall-lc"), null, null, null, null, 0, 20);
        assertThat((List<?>) lcEvents.get("content")).isEmpty();
        Map<String, Object> jiuwenEvents = alertService.listEvents(List.of("mobile-bank-jiuwen-java"), null, null, null, null, 0, 20);
        assertThat((List<?>) jiuwenEvents.get("content")).hasSize(1);

        // Manual ack transitions FIRING -> ACKED
        AlertEvent acked = alertService.ackEvent(fired.getId());
        assertThat(acked.getStatus()).isEqualTo("ACKED");

        // Recovery automatically transitions ACKED -> RESOLVED
        jiuwenBreaching.set(false);
        AlertEngineService.EvaluationSummary recoveryRun = engine.evaluateRulesNow();
        assertThat(recoveryRun.resolvedEvents()).isEqualTo(1);

        AlertEvent resolved = eventRepository.findById(fired.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo("RESOLVED");
        assertThat(resolved.getResolvedAt()).isNotNull();
        assertThat(resolved.getResolveReason()).isEqualTo(AlertEvent.ResolveReason.METRIC_RECOVERED);
        assertThat(alertService.toEventVO(resolved)).containsEntry("resolveReason", "METRIC_RECOVERED");
        assertThat(alertService.ackEvent(fired.getId()).getStatus()).isEqualTo("RESOLVED");
        assertThat(alertService.resolveEvent(fired.getId()).getResolveReason()).isEqualTo(resolved.getResolveReason());

        AlertEvent manual = eventRepository.save(AlertEvent.builder()
                .ruleId(rule.getId()).systemKey("credit-mall-lc").status("FIRING").triggeredAt(resolved.getTriggeredAt())
                .build());
        assertThat(alertService.resolveEvent(manual.getId()).getResolveReason())
                .isEqualTo(AlertEvent.ResolveReason.MANUAL_RESOLVED);

        AlertEvent historical = eventRepository.save(AlertEvent.builder()
                .ruleId(rule.getId()).systemKey("credit-mall-lc").status("RESOLVED")
                .triggeredAt(resolved.getTriggeredAt()).resolvedAt(resolved.getResolvedAt()).build());
        assertThat(alertService.resolveEvent(historical.getId()).getResolveReason()).isNull();
    }
}
