package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.alert.RuleEvaluationPort;
import com.observability.alert.RuleEvaluationResult;
import com.observability.alert.SqlRuleEvaluationAdapter;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.DerivedMetricEvaluator;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricIngestResult;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.metrics.RagHitRateProjection;
import com.observability.metrics.SatisfactionFunnelQueryAdapter;
import com.observability.metrics.SqlMetricQueryAdapter;
import com.observability.model.AlertEvent;
import com.observability.model.AlertRule;
import com.observability.model.AlertRuleSystemState;
import com.observability.model.Session;
import com.observability.redis.ObservabilityRedisKeys;
import com.observability.repository.AlertEventRepository;
import com.observability.repository.AlertRuleRepository;
import com.observability.repository.AlertRuleSystemStateRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.SessionRepository;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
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
    @Autowired
    private SessionRepository sessionRepository;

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
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getBreachStartedAt()).isNull();
                    assertThat(state.getActiveFingerprint()).isEqualTo(eventRepository.findAll().get(0).getFingerprint());
                });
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
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getBreachStartedAt()).isNull();
                    assertThat(state.getActiveFingerprint()).isNull();
                    assertThat(state.getCurrentValue()).isEqualTo(2200.0);
                    assertThat(state.getLastEvaluatedAt()).isEqualTo(nextBreach.plusSeconds(1));
                });
        assertThat(eventRepository.findAll()).isEmpty();
    }

    @Test
    void catalogSemanticChangeRestartsPersistedBreachAndEmitsCriticalEvent() throws Exception {
        String system = "mobile-bank-jiuwen-java";
        Instant firstBreach = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var entry = catalog.listCatalog().stream().filter(item -> item.metricId().equals("RUN-003"))
                .findFirst().orElseThrow();
        var sync = new AlertCatalogSyncService(catalog, ruleRepository, eventRepository);
        sync.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope("initial", "", "", List.of(entry)));
        AlertRule rule = ruleRepository.findByCatalogMetricId("RUN-003").get(0);
        rule.setDurationSeconds(60);
        ruleRepository.saveAndFlush(rule);
        SqlMetricQueryAdapter sql = useSqlMetricFacts();
        ingestRun003Timer(sql, system, firstBreach.minusSeconds(1), 12000.0, MetricDataStatus.FRESH);
        assertThat(engineAt(firstBreach).evaluateRulesForSystems(Set.of(system)).firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), system).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getRuleVersion()).isOne();
                    assertThat(state.getBreachStartedAt()).isEqualTo(firstBreach);
                });

        ObjectMapper mapper = new ObjectMapper();
        ObjectNode change = mapper.valueToTree(entry);
        change.put("riskThreshold", "11000");
        var changed = mapper.treeToValue(change, BackendMetricCatalog.MetricCatalogEntry.class);
        var revision = sync.syncPublication(new BackendMetricCatalog.MetricCatalogEnvelope(
                "new-risk", "", "", List.of(changed)));
        assertThat(revision.updatedCount()).isOne();
        Instant restartedAt = firstBreach.plusSeconds(65);
        assertThat(engineAt(restartedAt).evaluateRulesForSystems(Set.of(system)).firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), system).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getRuleVersion()).isEqualTo(2);
                    assertThat(state.getBreachStartedAt()).isEqualTo(restartedAt);
                });

        assertThat(engineAt(restartedAt.plusSeconds(61)).evaluateRulesForSystems(Set.of(system)).firedEvents()).isOne();
        assertThat(eventRepository.findAll()).singleElement().satisfies(event -> {
            assertThat(event.getSeverity()).isEqualTo("CRITICAL");
            assertThat(event.getRuleVersion()).isEqualTo(2);
            assertThat(event.getThreshold()).isEqualTo(11000.0);
        });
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
        AlertRule waiting = saveLowBadRule("RUN-021", 0.8);
        AlertRule satisfaction = saveLowBadRule("BUS-015", 0.8);
        AlertRule empty = saveLowBadRule("RUN-003", 5000.0);

        var result = engineAt(Instant.now()).evaluateRulesNow();

        assertThat(result.evaluatedRules()).isEqualTo(3);
        assertThat(result.firedEvents()).isZero();
        assertThat(result.resolvedEvents()).isZero();
        assertRuleObservation(waiting.getId(), MetricDataStatus.WAITING_SOURCE, null);
        assertRuleObservation(satisfaction.getId(), MetricDataStatus.NO_DATA, null);
        assertRuleObservation(empty.getId(), MetricDataStatus.NO_DATA, null);
        assertThat(eventRepository.count()).isZero();
        assertThat(systemStateRepository.findAll()).hasSize(6).allSatisfy(state -> {
            assertThat(state.getCurrentValue()).isNull();
            assertThat(state.getActiveFingerprint()).isNull();
            assertThat(state.getBreachStartedAt()).isNull();
            assertThat(state.getDataSourceStatus()).isEqualTo(state.getRuleId().equals(waiting.getId())
                    ? MetricDataStatus.WAITING_SOURCE : MetricDataStatus.NO_DATA);
        });
    }

    @Test
    void sessionSatisfactionUsesScopedGovernedQueryDuringSqlEvaluation() {
        String jiuwen = "mobile-bank-jiuwen-java";
        String credit = "credit-mall-lc";
        Instant at = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        SqlMetricQueryAdapter sql = useSqlMetricFacts();
        var governed = new MetricsQueryService(null, null, null, null, new ObjectMapper(),
                null, null, catalog, new DerivedMetricEvaluator(), new MetricThresholdEvaluator());
        governed.configureGovernedMetricPorts(sql, sql, "sql");
        governed.configureSatisfactionFunnelQueryPort(
                new SatisfactionFunnelQueryAdapter(sessionRepository, catalog, Duration.ofMinutes(10)));

        var rule = ruleRepository.saveAndFlush(AlertRule.builder()
                .ruleName("Low session satisfaction")
                .metricId("BUS-015")
                .source(AlertCatalogSyncService.SOURCE_CUSTOM)
                .operator("<")
                .threshold(0.8)
                .window("5m")
                .durationSeconds(300)
                .aggregation("LAST_VALUE")
                .severity("WARNING")
                .enabled(true)
                .build());
        sessionRepository.saveAllAndFlush(List.of(
                ratedSession(jiuwen, "jiuwen-satisfied", "satisfied", at.minusSeconds(20)),
                ratedSession(jiuwen, "jiuwen-neutral", "neutral", at.minusSeconds(10)),
                ratedSession(credit, "credit-satisfied", "satisfied", at.minusSeconds(10))));

        var firstEngine = engineAt(at);
        firstEngine.configureMetricsQueryService(governed);
        var first = firstEngine.evaluateRulesNow();
        assertThat(first.evaluatedSystems()).isEqualTo(2);
        assertThat(first.firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getDataSourceStatus()).isEqualTo(MetricDataStatus.FRESH);
                    assertThat(state.getCurrentValue()).isEqualTo(0.5);
                    assertThat(state.getBreachStartedAt()).isEqualTo(at);
                    assertThat(state.getActiveFingerprint()).isNull();
                });
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), credit).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getDataSourceStatus()).isEqualTo(MetricDataStatus.FRESH);
                    assertThat(state.getCurrentValue()).isEqualTo(1.0);
                    assertThat(state.getBreachStartedAt()).isNull();
                });

        var laterEngine = engineAt(at.plusSeconds(300));
        laterEngine.configureMetricsQueryService(governed);
        var later = laterEngine.evaluateRulesNow();
        assertThat(later.firedEvents()).isZero();
        assertThat(later.resolvedEvents()).isZero();
        assertRuleObservation(rule.getId(), MetricDataStatus.NO_DATA, null);
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getDataSourceStatus()).isEqualTo(MetricDataStatus.NO_DATA);
                    assertThat(state.getCurrentValue()).isEqualTo(0.5);
                    assertThat(state.getBreachStartedAt()).isEqualTo(at);
                });
        assertThat(eventRepository.count()).isZero();
        assertThat(metricFactRepository.count()).isZero();
    }

    private Session ratedSession(String system, String id, String rating, Instant completedAt) {
        return Session.builder()
                .sessionId(id)
                .systemKey(system)
                .producer("fixture-projection")
                .status("completed")
                .startTime(completedAt.minusSeconds(5))
                .endTime(completedAt)
                .satisfactionRating(rating)
                .build();
    }

    @Test
    void staleAndEmptySqlWindowsKeepTheSameFiringEventOpen() {
        String jiuwen = "mobile-bank-jiuwen-java";
        SqlMetricQueryAdapter sql = useSqlMetricFacts();
        AlertRule rule = saveLowBadRule("RUN-003", 5000.0);
        long priorFactCount = metricFactRepository.count();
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
        assertThat(metricFactRepository.count()).isEqualTo(priorFactCount + 2);
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow())
                .satisfies(state -> {
                    assertThat(state.getDataSourceStatus()).isEqualTo(MetricDataStatus.NO_DATA);
                    assertThat(state.getCurrentValue()).isEqualTo(2000.0);
                    assertThat(state.getBreachStartedAt()).isNull();
                    assertThat(state.getActiveFingerprint()).isEqualTo(eventRepository.findAll().get(0).getFingerprint());
                });
    }


    @Test
    void qlt011EvaluatesTwoSystemsAndPersistsSeparateStates() {
        String jiuwen = "mobile-bank-jiuwen-java";
        String spring = "mbank-demo";
        directory = new SystemDirectory() {
            @Override
            public List<RegisteredSystem> systems() {
                return List.of(
                        new RegisteredSystem(jiuwen, "jiuwen", Set.of("fixture-jiuwen"), "test", "ACTIVE"),
                        new RegisteredSystem(spring, "spring", Set.of("fixture-spring"), "test", "ACTIVE"));
            }

            @Override
            public Optional<String> systemKeyForProducer(String producer) {
                return Optional.empty();
            }
        };
        SqlMetricQueryAdapter sql = useSqlMetricFacts();
        var rule = ruleRepository.saveAndFlush(AlertRule.builder()
                .ruleName("RAG no-hit rate")
                .metricId("QLT-011")
                .source(AlertCatalogSyncService.SOURCE_CUSTOM)
                .threshold(0.4)
                .operator(">")
                .durationSeconds(0)
                .aggregation("LAST_VALUE")
                .window("5m")
                .severity("WARNING")
                .enabled(true)
                .notifyChannels("log-only")
                .build());

        Instant evaluationAt = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant sampleAt = evaluationAt.minusSeconds(2);
        var windowStart = evaluationAt.minusSeconds(300);
        for (String system : List.of(jiuwen, spring)) {
            double hits = system.equals(jiuwen) ? 2.0 : 9.0;
            var fact = MetricObservation.createRaw(
                    RagHitRateProjection.RAW_METRIC_ID,
                    RagHitRateProjection.RAW_CANONICAL_NAME,
                    sampleAt.minusSeconds(1), sampleAt, "raw", hits / 10.0, 10.0, hits,
                    null, null, null, List.of(), List.of(), Map.of("collection", "same-private-catalog"),
                    MetricInstrument.DISTRIBUTION_SUMMARY, MetricAggregationTemporality.DELTA,
                    "fixture", MetricDataStatus.FRESH, sampleAt).withSystemKey(system);
            assertThat(sql.ingest(fact)).isEqualTo(MetricIngestResult.INSERTED);
        }
        for (String system : List.of(jiuwen, spring)) {
            var query = catalog.governQuery("QLT-011", null, windowStart, evaluationAt, "5m", Map.of())
                    .withGrantedSystemKeys(List.of(system)).withSystemKey(system);
            var value = sql.query(query);
            assertThat(value.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(value.points()).last().satisfies(point ->
                    assertThat(point.value()).isCloseTo(system.equals(jiuwen) ? 0.8 : 0.1,
                            within(1e-9)));
        }
        var summary = engineAt(evaluationAt).evaluateRulesNow();
        assertThat(summary.evaluatedSystems()).isEqualTo(2);
        assertThat(summary.firedEvents()).isOne();
        entityManager.flush();
        entityManager.clear();
        assertThat(eventRepository.findAll()).singleElement().satisfies(event -> {
            assertThat(event.getRuleId()).isEqualTo(rule.getId());
            assertThat(event.getSystemKey()).isEqualTo(jiuwen);
            assertThat(event.getStatus()).isEqualTo("FIRING");
            assertThat(event.getMetricId()).isEqualTo("QLT-011");
            assertThat(event.getObservedValue()).isCloseTo(0.8, within(1e-9));
        });
        assertThat(systemStateRepository.findAll()).filteredOn(state -> state.getRuleId().equals(rule.getId()))
                .extracting(state -> state.getSystemKey())
                .as("Design 83 ALRT-EVAL-01 independent DB evaluation records for the registered systems")
                .containsExactlyInAnyOrder(jiuwen, spring);
        AlertRuleSystemState jiuwenState = systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow();
        AlertRuleSystemState springState = systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), spring).orElseThrow();
        assertThat(jiuwenState.getDataSourceStatus()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(jiuwenState.getCurrentValue()).isCloseTo(0.8, within(1e-9));
        assertThat(jiuwenState.getActiveFingerprint()).isEqualTo(eventRepository.findAll().get(0).getFingerprint());
        assertThat(springState.getDataSourceStatus()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(springState.getCurrentValue()).isCloseTo(0.1, within(1e-9));
        assertThat(springState.getActiveFingerprint()).isNull();
        assertThat(jiuwenState.getLastEvaluatedAt()).isEqualTo(evaluationAt);
        assertThat(springState.getLastEvaluatedAt()).isEqualTo(evaluationAt);

        Instant nextEvaluation = evaluationAt.plusSeconds(1);
        var scoped = engineAt(nextEvaluation).evaluateRulesForSystems(Set.of(spring));
        assertThat(scoped.evaluatedSystems()).isOne();
        assertThat(scoped.firedEvents()).isZero();
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), jiuwen).orElseThrow()
                .getLastEvaluatedAt()).isEqualTo(evaluationAt);
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), spring).orElseThrow()
                .getLastEvaluatedAt()).isEqualTo(nextEvaluation);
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
        AlertEvent acked = alertService.ackEvent(fired.getId(), fired.getSystemKey(), "operator-a", "Investigating");
        assertThat(acked.getStatus()).isEqualTo("ACKED");
        assertThat(acked.getAckBy()).isEqualTo("operator-a");
        assertThat(acked.getAckAt()).isNotNull();
        assertThat(acked.getAckNote()).isEqualTo("Investigating");
        AlertEvent repeated = alertService.ackEvent(fired.getId(), fired.getSystemKey(), "operator-b", "Duplicate request");
        assertThat(repeated.getAckBy()).isEqualTo("operator-a");
        assertThat(repeated.getAckAt()).isEqualTo(acked.getAckAt());
        assertThat(repeated.getAckNote()).isEqualTo("Investigating");

        // Recovery automatically transitions ACKED -> RESOLVED
        jiuwenBreaching.set(false);
        AlertEngineService.EvaluationSummary recoveryRun = engine.evaluateRulesNow();
        assertThat(recoveryRun.resolvedEvents()).isEqualTo(1);

        AlertEvent resolved = eventRepository.findById(fired.getId()).orElseThrow();
        assertThat(resolved.getStatus()).isEqualTo("RESOLVED");
        assertThat(resolved.getResolvedAt()).isNotNull();
        assertThat(resolved.getResolveReason()).isEqualTo(AlertEvent.ResolveReason.METRIC_RECOVERED);
        assertThat(systemStateRepository.findByRuleIdAndSystemKey(rule.getId(), "mobile-bank-jiuwen-java").orElseThrow()
                .getActiveFingerprint()).isNull();
        assertThat(alertService.toEventVO(resolved)).containsEntry("resolveReason", "METRIC_RECOVERED");
        assertThat(resolved.getAckAt()).isEqualTo(acked.getAckAt());
        assertThat(alertService.ackEvent(fired.getId(), fired.getSystemKey(), "operator-b", null).getStatus())
                .isEqualTo("RESOLVED");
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
        AlertEvent oldAck = eventRepository.save(AlertEvent.builder()
                .ruleId(rule.getId()).systemKey("credit-mall-lc").status("ACKED")
                .triggeredAt(resolved.getTriggeredAt()).build());
        AlertEvent replayedHistoricalAck = alertService.ackEvent(oldAck.getId(), oldAck.getSystemKey(), "operator-b", null);
        assertThat(replayedHistoricalAck.getStatus()).isEqualTo("ACKED");
        assertThat(replayedHistoricalAck.getAckAt()).isNull();
    }
}
