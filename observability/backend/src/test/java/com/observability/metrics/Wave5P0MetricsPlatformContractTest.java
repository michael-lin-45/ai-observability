package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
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
 * End-to-end contract tests for the 10 Wave-5 P0 promoted metrics across
 * catalog governance, OTLP ingestion, SQL fallback derivation, and Prometheus querying.
 */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class Wave5P0MetricsPlatformContractTest {

    private static final String JIUWEN = "mobile-bank-jiuwen-java";
    private static final String SPRING = "mbank-demo";
    private static final Instant NOW = Instant.parse("2026-11-29T06:00:00Z");

    @Autowired
    private MetricFactRepository facts;

    private final ObjectMapper mapper = new ObjectMapper();
    private BackendMetricCatalog catalog;
    private OtlpParserService parser;
    private SqlMetricQueryAdapter sql;
    private RecordingRuleDerivedQuery derived;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        SystemDirectory directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem(JIUWEN, "openjiuwen-v1", Set.of("workflow-bank"), null, "ACTIVE"),
                new RegisteredSystem(SPRING, "legacy-default-v1", Set.of("mbank-agent"), null, "ACTIVE")));
        when(directory.systemKeyForProducer("jiuwen-producer")).thenReturn(Optional.of(JIUWEN));
        when(directory.systemKeyForProducer("spring-producer")).thenReturn(Optional.of(SPRING));

        sql = new SqlMetricQueryAdapter(facts, mapper, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10), catalog);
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
                MetricRejectionLedger.memoryOnly(),
                new IngestMaskingPolicy(),
                false);
        derived = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator());
    }

    @Test
    void promotedTenMetricsAreAvailableAndTrulyMissingMetricsRemainWaiting() {
        for (String id : List.of(
                "AGT-016", "AGT-017", "AGT-018", "AGT-019", "AGT-020",
                "REL-003", "REL-006", "REL-015", "BUS-019", "QLT-024")) {
            assertThat(catalog.describe(id).status())
                    .as("promoted metric %s", id)
                    .isEqualTo(BackendMetricCatalog.ImplementationStatus.AVAILABLE);
        }
        for (String waitingSource : List.of("GOV-006", "RUN-021", "RUN-026", "USG-009", "USG-010")) {
            assertThat(catalog.describe(waitingSource).status())
                    .as("truly missing metric %s", waitingSource)
                    .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_SOURCE);
        }
        for (String waitingExternal : List.of("QLT-003", "GOV-001", "BUS-020")) {
            assertThat(catalog.describe(waitingExternal).status())
                    .as("external metric %s", waitingExternal)
                    .isEqualTo(BackendMetricCatalog.ImplementationStatus.WAITING_EXTERNAL);
        }
    }

    @Test
    void skillCountersDurationAndLoadFailureRateWorkFrameworkAgnostically() {
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.skill.execution.started.total", "1", 6,
                Map.of("skill_name", "fund_purchase_confirmation"), 30);
        ingestCounter(SPRING, "spring-producer", "ai.skill.execution.started.total", "1", 2,
                Map.of("skill_name", "transfer_confirm"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.skill.execution.total", "1", 4,
                Map.of("skill_name", "fund_purchase_confirmation", "outcome", "success"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.skill.execution.total", "1", 1,
                Map.of("skill_name", "fund_purchase_confirmation", "outcome", "error"), 30);
        ingestHistogram(JIUWEN, "jiuwen-producer", "ai.skill.execution.duration", "ms", 5, 500.0,
                Map.of("skill_name", "fund_purchase_confirmation"), 30);
        ingestCounter(SPRING, "spring-producer", "ai.skill.execution.total", "1", 2,
                Map.of("skill_name", "transfer_confirm", "outcome", "error"), 30);
        ingestCounter(SPRING, "spring-producer", "ai.skill.load.failed.total", "1", 2,
                Map.of("skill_name", "transfer_confirm", "error_type", "parse_error"), 30);

        MetricQueryResult agt016 = sql.query(catalog.governQuery("AGT-016", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of(JIUWEN)));
        assertThat(agt016.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(agt016.points()).hasSize(2);

        MetricQueryResult agt017 = sql.query(catalog.governQuery("AGT-017", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of(JIUWEN)));
        assertThat(agt017.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(agt017.points()).singleElement().extracting(MetricPoint::value).isEqualTo(100.0);

        MetricQueryResult agt018Jiuwen = derived.evaluate(
                catalog.governQuery("AGT-018", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(agt018Jiuwen.points()).singleElement().extracting(MetricPoint::value).isEqualTo(4.0 / 6.0);

        MetricQueryResult agt018Spring = derived.evaluate(
                catalog.governQuery("AGT-018", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SPRING)),
                sql::query);
        assertThat(agt018Spring.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);

        MetricQueryResult agt019Jiuwen = derived.evaluate(
                catalog.governQuery("AGT-019", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(agt019Jiuwen.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);

        MetricQueryResult agt019Spring = derived.evaluate(
                catalog.governQuery("AGT-019", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SPRING)),
                sql::query);
        assertThat(agt019Spring.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.5);
    }

    @Test
    void unifiedToolCounterAndExternalDependencyRejectsUnboundedDependency() {
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.tool.execution.total", "{call}", 3,
                Map.of("tool_name", "execute_transfer", "outcome", "success"), 30);
        ingestCounter(SPRING, "spring-producer", "gen_ai.tool.calls", "1", 2,
                Map.of("tool_name", "query_balance"), 30);
        ingestHistogram(JIUWEN, "jiuwen-producer", "ai.external.dependency.duration", "ms", 4, 200.0,
                Map.of("dependency", "rag_vector", "outcome", "success"), 30);
        ingestHistogram(JIUWEN, "jiuwen-producer", "ai.external.dependency.duration", "ms", 1, 999.0,
                Map.of("dependency", "https://evil.example/raw-url", "outcome", "success"), 30);

        MetricQueryResult agt020 = sql.query(catalog.governQuery("AGT-020", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of(JIUWEN, SPRING)));
        assertThat(agt020.points()).hasSize(2);

        MetricQueryResult rel015 = sql.query(catalog.governQuery("REL-015", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of(JIUWEN)));
        assertThat(rel015.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(50.0);
            assertThat(point.tags()).containsEntry("dependency", "rag_vector");
        });
    }

    @Test
    void requestOutcomeIntentRoutingAndBus019ReuseWorkPerSystem() {
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.request.outcome.total", "1", 2,
                Map.of("outcome", "success", "status_class", "2xx"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.request.outcome.total", "1", 1,
                Map.of("outcome", "fallback", "status_class", "2xx"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.request.outcome.total", "1", 1,
                Map.of("outcome", "error", "status_class", "5xx"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.request.outcome.total", "1", 5,
                Map.of("outcome", "bogus_unknown", "status_class", "2xx"), 30);

        ingestCounter(JIUWEN, "jiuwen-producer", "ai.intent.routing.total", "1", 1,
                Map.of("confidence_bucket", "low", "ambiguous", "true", "confidence_threshold_version", "v1"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.intent.routing.total", "1", 1,
                Map.of("confidence_bucket", "normal", "ambiguous", "true", "confidence_threshold_version", "v1"), 30);
        ingestCounter(JIUWEN, "jiuwen-producer", "ai.intent.routing.total", "1", 2,
                Map.of("confidence_bucket", "normal", "ambiguous", "false", "confidence_threshold_version", "v1"), 30);

        ingestHistogram(JIUWEN, "jiuwen-producer", "deepflux.rag.retrieval.hit_rate", "1", 4, 3.0,
                Map.of("collection", "demo-product-catalog-v1"), 30);

        MetricQueryResult rel003 = derived.evaluate(
                catalog.governQuery("REL-003", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(rel003.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.5);

        MetricQueryResult rel006 = derived.evaluate(
                catalog.governQuery("REL-006", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(rel006.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.5);

        MetricQueryResult qlt024 = derived.evaluate(
                catalog.governQuery("QLT-024", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(qlt024.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.5);

        MetricQueryResult bus019 = derived.evaluate(
                catalog.governQuery("BUS-019", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(JIUWEN)),
                sql::query);
        assertThat(bus019.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.25);
    }

    private void ingestCounter(
            String systemKey, String producerId, String name, String unit, long value,
            Map<String, String> attrs, int secondsAgo) {
        Instant end = NOW.minusSeconds(secondsAgo);
        Instant start = end.minusSeconds(30);
        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", "workflow-bank"),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", "workflow.lifecycle"),
                                "metrics", List.of(Map.of(
                                        "name", name,
                                        "unit", unit,
                                        "sum", Map.of(
                                                "aggregationTemporality", "AGGREGATION_TEMPORALITY_DELTA",
                                                "isMonotonic", true,
                                                "dataPoints", List.of(Map.of(
                                                        "startTimeUnixNano", nanos(start),
                                                        "timeUnixNano", nanos(end),
                                                        "asInt", String.valueOf(value),
                                                        "attributes", toAttrList(attrs)))))))))));
        parser.parseMetrics(mapper.convertValue(payload, OtlpMetricPayload.class));
    }

    private void ingestHistogram(
            String systemKey, String producerId, String name, String unit, long count, double sum,
            Map<String, String> attrs, int secondsAgo) {
        Instant end = NOW.minusSeconds(secondsAgo);
        Instant start = end.minusSeconds(30);
        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", "workflow-bank"),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", "workflow.lifecycle"),
                                "metrics", List.of(Map.of(
                                        "name", name,
                                        "unit", unit,
                                        "histogram", Map.of(
                                                "aggregationTemporality", "AGGREGATION_TEMPORALITY_DELTA",
                                                "dataPoints", List.of(Map.of(
                                                        "startTimeUnixNano", nanos(start),
                                                        "timeUnixNano", nanos(end),
                                                        "count", String.valueOf(count),
                                                        "sum", sum,
                                                        "bucketCounts", List.of(String.valueOf(count)),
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
        return String.valueOf(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
    }
}
