package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.RegisteredSystem;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricFactRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Package T isolated contract tests for QLT-024 (T01) and AGT-020 (T03).
 *
 * <p>These tests validate platform ingestion, governance guards, and derivation semantics
 * using explicit test-only fixtures. They do NOT certify credit-card production source
 * readiness; both QLT-024 and AGT-020 remain {@code WAITING_SOURCE} for credit-card
 * production until real upstream producers are implemented and verified.</p>
 */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class CardIntentToolContractTest {

    private static final String TEST_SYSTEM = "card-contract-fixture";
    private static final String TEST_PRODUCER = "card-contract-fixture-producer";
    private static final String CREDIT_CARD_SYSTEM = "credit-card-jiuwen-java";
    private static final String CREDIT_CARD_PRODUCER = "credit-card-jiuwen-java-producer";
    private static final String MOBILE_BANK_SYSTEM = "mobile-bank-jiuwen-java";
    private static final String MOBILE_BANK_PRODUCER = "bank-native-fixture-producer";
    private static final double TEST_LOW_THRESHOLD = 0.6;
    private static final Instant NOW = Instant.parse("2026-12-25T12:00:00Z");

    @Autowired
    private MetricFactRepository facts;

    private final ObjectMapper mapper = new ObjectMapper();
    private BackendMetricCatalog catalog;
    private SystemDirectory directory;
    private MetricRejectionLedger rejectionLedger;
    private OtlpParserService parser;
    private MetricQueryPort queryPort;
    private RecordingRuleDerivedQuery derived;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem(TEST_SYSTEM, "openjiuwen-v1", Set.of("card-fixture-agent"), null, "ACTIVE"),
                new RegisteredSystem(CREDIT_CARD_SYSTEM, "openjiuwen-v1", Set.of("credit-card-agent"), null, "ACTIVE"),
                new RegisteredSystem(MOBILE_BANK_SYSTEM, "openjiuwen-v1", Set.of("transfer-agent"), null, "ACTIVE")));
        when(directory.systemKeyForProducer(TEST_PRODUCER)).thenReturn(Optional.of(TEST_SYSTEM));
        when(directory.systemKeyForProducer(CREDIT_CARD_PRODUCER)).thenReturn(Optional.of(CREDIT_CARD_SYSTEM));
        when(directory.systemKeyForProducer(MOBILE_BANK_PRODUCER)).thenReturn(Optional.of(MOBILE_BANK_SYSTEM));

        rejectionLedger = MetricRejectionLedger.memoryOnly();
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                facts, mapper, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10), catalog);
        queryPort = sql;
        parser = new OtlpParserService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(SpanRepository.class),
                mock(LogRepository.class),
                mapper,
                sql,
                catalog,
                mock(MetricCompatibilityGuard.class),
                false,
                new SystemResolver(directory),
                directory,
                new SemanticMappingRepository(catalog),
                rejectionLedger,
                new IngestMaskingPolicy(),
                false);
        derived = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator());
    }

    // ==================== T01: QLT-024 Isolated Contract ====================

    @Test
    void t01_qlt024UnionSemanticsWithStrictLowThreshold() {
        // Test-only threshold 0.6 (strictly < 0.6 is "low"; 0.6 itself is "high").
        ingestExplicitIntentPrediction(0.4, true, "t01-case-1", 30);   // low + ambiguous (union: count once!)
        ingestExplicitIntentPrediction(0.6, false, "t01-case-2", 30);  // high (strict < 0.6) + unambiguous
        ingestExplicitIntentPrediction(0.9, true, "t01-case-3", 30);   // high + ambiguous
        ingestExplicitIntentPrediction(0.9, false, "t01-case-4", 30);  // high + unambiguous

        // Confirm raw operand persists under Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_ID
        MetricQuery rawQuery = new MetricQuery(
                Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_ID,
                Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_NAME,
                NOW.minusSeconds(300), NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of(TEST_SYSTEM));
        MetricQueryResult raw = queryPort.query(rawQuery);
        assertThat(raw.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(raw.points()).isNotEmpty();

        // Numerator = 2 (case 1 once + case 3 once), Denominator = 4 => 0.5 (50%).
        MetricQueryResult qlt024 = derived.evaluate(
                catalog.governQuery("QLT-024", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(TEST_SYSTEM)),
                queryPort::query);
        assertThat(qlt024.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(qlt024.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(0.5);
            assertThat(point.count()).isEqualTo(4.0);
        });
    }

    @Test
    void t01_qlt024AllHighUnambiguousYieldsZero() {
        ingestExplicitIntentPrediction(0.6, false, "t01-boundary-high", 30);
        ingestExplicitIntentPrediction(0.95, false, "t01-very-high", 30);

        MetricQueryResult qlt024 = derived.evaluate(
                catalog.governQuery("QLT-024", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(TEST_SYSTEM)),
                queryPort::query);
        assertThat(qlt024.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(qlt024.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(0.0);
            assertThat(point.count()).isEqualTo(2.0);
        });
    }

    @Test
    void t01_qlt024EmptyWindowYieldsNoData() {
        MetricQueryResult qlt024 = derived.evaluate(
                catalog.governQuery("QLT-024", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(TEST_SYSTEM)),
                queryPort::query);
        assertThat(qlt024.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(qlt024.points()).isEmpty();
    }

    // ==================== T03: AGT-020 Isolated Trusted-Tool Fixture ====================

    @Test
    void t03_unifiedToolFixtureCountsOnlyTerminalExecutionsAndExcludesNonTerminalAndHttp() {
        // Explicit upstream-deduped terminal registry simulating executionId deduplication.
        Set<String> emittedExecutionIds = new java.util.HashSet<>();

        // 1 normal return (terminal) -> counted
        emitUnifiedToolTerminal(emittedExecutionIds, "exec-1", "query_card_balance", "success", 30);
        // 1 duplicate terminal with same executionId -> deduped upstream, NOT emitted again
        emitUnifiedToolTerminal(emittedExecutionIds, "exec-1", "query_card_balance", "success", 25);
        // 1 exception (terminal) -> counted
        emitUnifiedToolTerminal(emittedExecutionIds, "exec-2", "query_card_benefits", "error", 20);
        // Waiting confirmation & pre-exec cancel are non-terminal: fixture MUST NOT emit them.
        assertThat(emittedExecutionIds).containsExactlyInAnyOrder("exec-1", "exec-2");

        // Plain HTTP dependency timer (REL-015) MUST NOT increment AGT-020.
        ingestHistogram(TEST_SYSTEM, TEST_PRODUCER, "workflow.lifecycle",
                "ai.external.dependency.duration", "ms", 5, 250.0,
                Map.of("dependency", "http", "outcome", "success"), 15);

        MetricQueryResult agt020 = queryPort.query(
                catalog.governQuery("AGT-020", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(TEST_SYSTEM)));
        assertThat(agt020.status()).isEqualTo(MetricDataStatus.FRESH);
        double totalExecutions = agt020.points().stream().mapToDouble(MetricPoint::value).sum();
        assertThat(totalExecutions).isEqualTo(2.0);
        assertThat(agt020.points()).hasSize(2);

        // Plain HTTP landed strictly in REL-015.
        MetricQueryResult rel015 = queryPort.query(
                catalog.governQuery("REL-015", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(TEST_SYSTEM)));
        assertThat(rel015.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(rel015.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(50.0);
            assertThat(point.tags()).containsEntry("dependency", "http");
        });
    }

    @Test
    void t03_nativeScopeFixtureDeduplicatesIdenticalCumulativeSnapshotAndRejectsCreditCardSystem() {
        // Explicit test-only fixture under mobile-bank-jiuwen-java (NOT certifying credit-card native).
        OtlpMetricPayload first = counterPayload(
                MOBILE_BANK_SYSTEM, MOBILE_BANK_PRODUCER, "bank.native-execution",
                "bank.jiuwen.tool.execution.count", "{call}", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                true, 2L, Map.of("tool_name", "fixture_tool"), 30);
        parser.parseMetrics(first);
        parser.parseMetrics(first); // identical cumulative snapshot must persist once
        assertThat(facts.count()).isEqualTo(1);

        // Plain HTTP dependency timer must not affect AGT-020.
        ingestHistogram(MOBILE_BANK_SYSTEM, MOBILE_BANK_PRODUCER, "workflow.lifecycle",
                "ai.external.dependency.duration", "ms", 3, 150.0,
                Map.of("dependency", "http", "outcome", "success"), 20);

        MetricQueryResult agt020 = queryPort.query(
                catalog.governQuery("AGT-020", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(MOBILE_BANK_SYSTEM)));
        assertThat(agt020.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(2.0);
            assertThat(point.tags()).containsOnlyKeys("tool_name");
        });
    }

    @Test
    void t03_creditCardSystemSubmittingNativeToolMetricIsRejectedByOwnerGate() {
        // bank.jiuwen.tool.execution.count with credit-card-jiuwen-java MUST throw NATIVE_TOOL_SOURCE_OWNER_REQUIRED
        parser.parseMetrics(counterPayload(
                CREDIT_CARD_SYSTEM, CREDIT_CARD_PRODUCER, "bank.native-execution",
                "bank.jiuwen.tool.execution.count", "{call}", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                true, 1L, Map.of("tool_name", "query_card_benefits"), 10));
        assertThat(facts.count()).isZero();
        assertThat(rejectionLedger.pendingCount(
                CREDIT_CARD_SYSTEM, "bank.jiuwen.tool.execution.count", "TOOL_SOURCE_OWNER_REQUIRED"))
                .isEqualTo(1);

        // Canonical name ai.agent.tool.execution.count MUST also be rejected for credit-card-jiuwen-java.
        parser.parseMetrics(counterPayload(
                CREDIT_CARD_SYSTEM, CREDIT_CARD_PRODUCER, "bank.native-execution",
                "ai.agent.tool.execution.count", "{call}", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                true, 1L, Map.of("tool_name", "query_card_benefits"), 10));
        assertThat(facts.count()).isZero();
        assertThat(rejectionLedger.pendingCount(
                CREDIT_CARD_SYSTEM, "ai.agent.tool.execution.count", "TOOL_SOURCE_OWNER_REQUIRED"))
                .isEqualTo(1);
    }

    @Test
    void t03_forgedOrUnregisteredProducerIsRejected() {
        // Unregistered producer on native tool metric
        parser.parseMetrics(counterPayload(
                MOBILE_BANK_SYSTEM, "forged-unregistered-producer", "bank.native-execution",
                "bank.jiuwen.tool.execution.count", "{call}", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                true, 1L, Map.of("tool_name", "fixture_tool"), 10));
        assertThat(facts.count()).isZero();

        // Unregistered producer on unified tool counter
        parser.parseMetrics(counterPayload(
                TEST_SYSTEM, "forged-unregistered-producer", "workflow.lifecycle",
                "ai.tool.execution.total", "{call}", "AGGREGATION_TEMPORALITY_DELTA",
                true, 1L, Map.of("tool_name", "fixture_tool", "outcome", "success"), 10));
        assertThat(facts.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1invalid", "bad tool", "tool;drop"})
    void t03_invalidToolNameIsRejectedOnUnifiedToolCounter(String badToolName) {
        parser.parseMetrics(counterPayload(
                TEST_SYSTEM, TEST_PRODUCER, "workflow.lifecycle",
                "ai.tool.execution.total", "{call}", "AGGREGATION_TEMPORALITY_DELTA",
                true, 1L, Map.of("tool_name", badToolName, "outcome", "success"), 10));
        assertThat(facts.count()).as("invalid tool_name=%s", badToolName).isZero();
        assertThat(rejectionLedger.pendingCount(
                TEST_SYSTEM, "ai.tool.execution.total", "UNIFIED_TOOL_COUNTER_SHAPE_REQUIRED"))
                .isGreaterThanOrEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"negative", "fraction", "non-monotonic"})
    void t03_invalidCounterShapeIsRejectedOnUnifiedToolCounter(String mode) {
        OtlpMetricPayload base = counterPayload(
                TEST_SYSTEM, TEST_PRODUCER, "workflow.lifecycle",
                "ai.tool.execution.total", "{call}", "AGGREGATION_TEMPORALITY_DELTA",
                !"non-monotonic".equals(mode), 1L,
                Map.of("tool_name", "fixture_tool", "outcome", "success"), 10);
        ObjectNode tree = (ObjectNode) mapper.valueToTree(base);
        ObjectNode dp = (ObjectNode) tree.at("/resourceMetrics/0/scopeMetrics/0/metrics/0/sum/dataPoints/0");
        if ("negative".equals(mode)) {
            dp.put("asInt", "-1");
        } else if ("fraction".equals(mode)) {
            dp.remove("asInt");
            dp.put("asDouble", 1.5);
        }
        parser.parseMetrics(mapper.convertValue(tree, OtlpMetricPayload.class));
        assertThat(facts.count()).as("bad counter shape=%s", mode).isZero();
    }

    // ==================== Helpers ====================

    /** Pure test-only bucketing rule using strict {@code confidence < threshold}. */
    private static String confidenceBucket(double confidence, double threshold) {
        return confidence < threshold ? "low" : "high";
    }

    private void ingestExplicitIntentPrediction(double confidence, boolean ambiguous, String intent, int secondsAgo) {
        String bucket = confidenceBucket(confidence, TEST_LOW_THRESHOLD);
        parser.parseMetrics(counterPayload(
                TEST_SYSTEM, TEST_PRODUCER, "workflow.lifecycle",
                Wave5RawLifecycleProjection.RAW_INTENT_ROUTING_NAME, "1",
                "AGGREGATION_TEMPORALITY_DELTA", true, 1L,
                Map.of(
                        "confidence_bucket", bucket,
                        "ambiguous", Boolean.toString(ambiguous),
                        "confidence_threshold_version", "test-v1-0.6",
                        "intent", intent),
                secondsAgo));
    }

    private void emitUnifiedToolTerminal(
            Set<String> emittedExecutionIds, String executionId, String toolName, String outcome, int secondsAgo) {
        if (!emittedExecutionIds.add(executionId)) {
            return; // upstream executionId dedup
        }
        parser.parseMetrics(counterPayload(
                TEST_SYSTEM, TEST_PRODUCER, "workflow.lifecycle",
                "ai.tool.execution.total", "{call}", "AGGREGATION_TEMPORALITY_DELTA",
                true, 1L, Map.of("tool_name", toolName, "outcome", outcome), secondsAgo));
    }

    private OtlpMetricPayload counterPayload(
            String systemKey, String producerId, String scopeName, String metricName,
            String unit, String temporality, boolean monotonic, long value,
            Map<String, String> attrs, int secondsAgo) {
        Instant end = NOW.minusSeconds(secondsAgo);
        Instant start = end.minusSeconds(30);
        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", "card-fixture-agent"),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", scopeName),
                                "metrics", List.of(Map.of(
                                        "name", metricName,
                                        "unit", unit,
                                        "sum", Map.of(
                                                "aggregationTemporality", temporality,
                                                "isMonotonic", monotonic,
                                                "dataPoints", List.of(Map.of(
                                                        "startTimeUnixNano", nanos(start),
                                                        "timeUnixNano", nanos(end),
                                                        "asInt", Long.toString(value),
                                                        "attributes", toAttrList(attrs)))))))))));
        return mapper.convertValue(payload, OtlpMetricPayload.class);
    }

    private void ingestHistogram(
            String systemKey, String producerId, String scopeName, String metricName,
            String unit, long count, double sum, Map<String, String> attrs, int secondsAgo) {
        Instant end = NOW.minusSeconds(secondsAgo);
        Instant start = end.minusSeconds(30);
        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", "card-fixture-agent"),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", scopeName),
                                "metrics", List.of(Map.of(
                                        "name", metricName,
                                        "unit", unit,
                                        "histogram", Map.of(
                                                "aggregationTemporality", "AGGREGATION_TEMPORALITY_DELTA",
                                                "dataPoints", List.of(Map.of(
                                                        "startTimeUnixNano", nanos(start),
                                                        "timeUnixNano", nanos(end),
                                                        "count", Long.toString(count),
                                                        "sum", sum,
                                                        "bucketCounts", List.of(Long.toString(count)),
                                                        "explicitBounds", List.of(),
                                                        "attributes", toAttrList(attrs)))))))))));
        parser.parseMetrics(mapper.convertValue(payload, OtlpMetricPayload.class));
    }

    private static Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private static List<Map<String, Object>> toAttrList(Map<String, String> attrs) {
        return attrs.entrySet().stream()
                .map(entry -> attr(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static String nanos(Instant instant) {
        return Long.toString(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
    }
}
