package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.alert.RuleEvaluationPort;
import com.observability.alert.RuleEvaluationResult;
import com.observability.alert.SqlRuleEvaluationAdapter;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricIngestResult;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.metrics.SqlMetricQueryAdapter;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.AlertRuleSystemStateRepository;
import com.observability.repository.MetricFactRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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

    @Autowired
    private AlertRuleSystemStateRepository systemStateRepository;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private MetricFactRepository metricFactRepository;

    private BackendMetricCatalog catalog;
    private AlertEngineService engine;
    private AlertService alertService;
    private SystemDirectory directory;
    private RuleEvaluationPort port;
    private AtomicBoolean jiuwenBreaching;
    private AtomicBoolean creditBreaching;
    private AtomicReference<MetricDataStatus> jiuwenDataStatus;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        jiuwenBreaching = new AtomicBoolean(true);
        creditBreaching = new AtomicBoolean(false);
        jiuwenDataStatus = new AtomicReference<>(MetricDataStatus.FRESH);

        directory = new SystemDirectory() {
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

        port = new RuleEvaluationPort() {
            @Override
            public RuleEvaluationResult evaluate(com.observability.alert.AlertRuleDefinition rule, Instant at) {
                throw new UnsupportedOperationException("System-scoped evaluate must be used");
            }

            @Override
            public RuleEvaluationResult evaluate(com.observability.alert.AlertRuleDefinition rule, String systemKey, Instant at) {
                boolean jiuwen = "mobile-bank-jiuwen-java".equals(systemKey);
                MetricDataStatus status = jiuwen ? jiuwenDataStatus.get() : MetricDataStatus.FRESH;
                if (status != MetricDataStatus.FRESH) {
                    return new RuleEvaluationResult(rule.metricId(), null, 0L, status,
                            at.minusSeconds(300), at, null, "sql");
                }
                double val = "RUN-003".equals(rule.metricId())
                        ? (jiuwen ? (jiuwenBreaching.get() ? 6500.0 : 2200.0)
                                : (creditBreaching.get() ? 6500.0 : 1200.0))
                        : 100.0;
                return new RuleEvaluationResult(rule.metricId(), val, 10L, status,
                        at.minusSeconds(300), at, at, "sql");
            }
        };

        engine = createEngine(Clock.systemUTC());
        alertService = new AlertService(ruleRepository, eventRepository, catalog, new MetricThresholdEvaluator());
    }

    private AlertEngineService createEngine(Clock clock) {
        AlertEngineService evaluator = new AlertEngineService(
                ruleRepository, eventRepository, systemStateRepository, new LogNotifier(),
                mock(StringRedisTemplate.class), mock(RedisMetricsService.class),
                new ObservabilityRedisKeys("test:obs"), catalog, new MetricThresholdEvaluator(), clock);
        evaluator.configureEvaluationTransactions(transactions);
        evaluator.configureSystemDirectory(directory);
        evaluator.configureRuleEvaluationPorts(port, port, "sql");
        return evaluator;
    }

    private AlertEngineService engineAt(Instant instant) {
        entityManager.flush();
        entityManager.clear();
        return createEngine(Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    void pendingBreachSurvivesEngineRecreationAndStaysPerSystem() {
        String jiuwen = "mobile-bank-jiuwen-java";
        String credit = "credit-mall-lc";
        Instant firstBreach = Instant.parse("2026-12-02T00:00:00Z");
        AlertRule rule = saveDurationRule();

        assertThat(engineAt(firstBreach).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        assertThat(eventRepository.findAll()).isEmpty();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow()
                .getBreachStartedAt()).isEqualTo(firstBreach);

        creditBreaching.set(true);
        Instant creditBreach = firstBreach.plusSeconds(30);
        assertThat(engineAt(creditBreach).evaluateRulesForSystems(Set.of(credit)).firedEvents()).isZero();
        assertThat(engineAt(firstBreach.plusSeconds(59)).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        assertThat(engineAt(firstBreach.plusSeconds(65)).evaluateRulesNow().firedEvents()).isOne();

        assertThat(eventRepository.findAll()).singleElement().satisfies(event -> {
            assertThat(event.getSystemKey()).isEqualTo(jiuwen);
            assertThat(event.getStatus()).isEqualTo("FIRING");
            assertThat(event.getTriggeredAt()).isEqualTo(firstBreach.plusSeconds(65));
        });
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen)).isEmpty();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), credit).orElseThrow()
                .getBreachStartedAt()).isEqualTo(creditBreach);
        assertThat(engineAt(firstBreach.plusSeconds(66)).evaluateRulesNow().firedEvents()).isZero();
        assertThat(eventRepository.count()).isOne();
    }

    @Test
    void ruleEditsAndFreshRecoveryResetOnlyThePendingBreach() {
        String jiuwen = "mobile-bank-jiuwen-java";
        Instant firstBreach = Instant.parse("2026-12-02T00:00:00Z");
        AlertRule rule = saveDurationRule();

        assertThat(engineAt(firstBreach).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        AlertRule edited = alertService.updateRule(rule.getId(), AlertRule.builder().threshold(5500.0).build());
        Instant nextBreach = firstBreach.plusSeconds(65);
        assertThat(engineAt(nextBreach).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getRuleVersion()).isEqualTo(edited.getVersion());
                    assertThat(state.getBreachStartedAt()).isEqualTo(nextBreach);
                });

        jiuwenBreaching.set(false);
        assertThat(engineAt(nextBreach.plusSeconds(1)).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen)).isEmpty();
        assertThat(eventRepository.findAll()).isEmpty();
    }

    @Test
    void missingEvidenceNeitherClearsThePendingAnchorNorResolvesAnOpenEvent() {
        String jiuwen = "mobile-bank-jiuwen-java";
        Instant firstBreach = Instant.parse("2026-12-02T00:00:00Z");
        AlertRule rule = saveDurationRule();
        assertThat(engineAt(firstBreach).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();

        jiuwenDataStatus.set(MetricDataStatus.NO_DATA);
        assertThat(engineAt(firstBreach.plusSeconds(62)).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow()
                .getBreachStartedAt()).isEqualTo(firstBreach);
        assertThat(eventRepository.findAll()).isEmpty();

        jiuwenDataStatus.set(MetricDataStatus.FRESH);
        assertThat(engineAt(firstBreach.plusSeconds(65)).evaluateRulesForSystems(Set.of(jiuwen)).firedEvents()).isOne();
        jiuwenDataStatus.set(MetricDataStatus.STALE);
        var stale = engineAt(firstBreach.plusSeconds(66)).evaluateRulesForSystems(Set.of(jiuwen));
        assertThat(stale.firedEvents()).isZero();
        assertThat(stale.resolvedEvents()).isZero();
        assertThat(eventRepository.findAll()).singleElement().satisfies(event ->
                assertThat(event.getStatus()).isEqualTo("FIRING"));
    }

    @Test
    void waitingSourceAndEmptySqlWindowNeverTriggerLowBadAlerts() {
        useSqlMetricFacts();
        AlertRule waiting = saveLowBadRule("BUS-015", 0.8);
        AlertRule empty = saveLowBadRule("RUN-003", 5000.0);

        var result = engineAt(Instant.now()).evaluateRulesNow();

        assertThat(result.evaluatedRules()).isEqualTo(2);
        assertThat(result.firedEvents()).isZero();
        assertThat(result.resolvedEvents()).isZero();
        assertRuleObservation(waiting.getId(), MetricDataStatus.WAITING_SOURCE, null);
        assertRuleObservation(empty.getId(), MetricDataStatus.NO_DATA, null);
        assertThat(eventRepository.count()).isZero();
        assertThat(systemStateRepository.count()).isZero();
    }

    @Test
    void staleAndEmptySqlWindowsKeepTheSameFiringEventOpen() {
        String jiuwen = "mobile-bank-jiuwen-java";
        SqlMetricQueryAdapter sql = useSqlMetricFacts();
        AlertRule rule = saveLowBadRule("RUN-003", 5000.0);
        Instant freshAt = Instant.now().minusSeconds(600);
        ingestRun003Timer(sql, jiuwen, freshAt.minusSeconds(1), 2000.0, MetricDataStatus.FRESH);

        assertThat(engineAt(freshAt).evaluateRulesNow().firedEvents()).isOne();
        assertRuleObservation(rule.getId(), MetricDataStatus.FRESH, 2000.0);
        Long eventId = eventRepository.findAll().get(0).getId();

        Instant staleAt = freshAt.plusSeconds(350);
        ingestRun003Timer(sql, jiuwen, staleAt.minusSeconds(1), 8000.0, MetricDataStatus.STALE);
        var stale = engineAt(staleAt).evaluateRulesNow();
        assertThat(stale.firedEvents()).isZero();
        assertThat(stale.resolvedEvents()).isZero();
        assertRuleObservation(rule.getId(), MetricDataStatus.STALE, null);

        // Advance the evaluation window past both recorded samples, without deleting evidence.
        var empty = engineAt(staleAt.plusSeconds(901)).evaluateRulesNow();
        assertThat(empty.firedEvents()).isZero();
        assertThat(empty.resolvedEvents()).isZero();
        assertRuleObservation(rule.getId(), MetricDataStatus.NO_DATA, null);
        assertThat(eventRepository.findAll()).singleElement().satisfies(event -> {
            assertThat(event.getId()).isEqualTo(eventId);
            assertThat(event.getSystemKey()).isEqualTo(jiuwen);
            assertThat(event.getStatus()).isEqualTo("FIRING");
            assertThat(event.getObservedValue()).isEqualTo(2000.0);
            assertThat(event.getResolvedAt()).isNull();
        });
        assertThat(metricFactRepository.count()).isEqualTo(2);
    }

    private SqlMetricQueryAdapter useSqlMetricFacts() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                metricFactRepository, new ObjectMapper(), Duration.ofHours(1), catalog);
        port = new SqlRuleEvaluationAdapter(catalog, sql);
        return sql;
    }

    private AlertRule saveLowBadRule(String metricId, double threshold) {
        return ruleRepository.saveAndFlush(AlertRule.builder()
                .ruleName("Low threshold: " + metricId)
                .metricId(metricId)
                .source(AlertCatalogSyncService.SOURCE_CUSTOM)
                .operator("<")
                .threshold(threshold)
                .durationSeconds(0)
                .aggregation("P95")
                .severity("WARNING")
                .enabled(true)
                .build());
    }

    private void ingestRun003Timer(SqlMetricQueryAdapter sql, String systemKey, Instant at, double value,
                                   MetricDataStatus status) {
        String canonicalName = catalog.governQuery("RUN-003", null, at.minusSeconds(300), at, "5m", Map.of())
                .canonicalName();
        var fact = MetricObservation.createRaw("RUN-003", canonicalName, at.minusSeconds(10), at, "5m",
                value, 1.0, value, value, value, value, List.of(), List.of(), Map.of(),
                MetricInstrument.TIMER, MetricAggregationTemporality.DELTA, "test-fixture", status, at)
                .withSystemKey(systemKey);
        assertThat(sql.ingest(fact)).isEqualTo(MetricIngestResult.INSERTED);
    }

    private void assertRuleObservation(Long ruleId, MetricDataStatus status, Double value) {
        var stored = ruleRepository.findById(ruleId).orElseThrow();
        assertThat(stored.getDataSourceStatus()).isEqualTo(status.name());
        assertThat(stored.getCurrentValue()).isEqualTo(value);
    }

    private AlertRule saveDurationRule() {
        return ruleRepository.saveAndFlush(AlertRule.builder()
                .ruleName("Duration across evaluator restart")
                .metricId("RUN-003")
                .source(AlertCatalogSyncService.SOURCE_CUSTOM)
                .threshold(5000.0)
                .operator(">")
                .durationSeconds(60)
                .severity("WARNING")
                .enabled(true)
                .notifyChannels("log-only")
                .build());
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
