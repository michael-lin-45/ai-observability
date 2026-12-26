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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * End-to-end backend contract tests for Retrieval 4 Metrics (RUN-006/007/008, QLT-011)
 * covering R05, R06, and R10 via OtlpParserService -> H2 -> SqlMetricQueryAdapter + RecordingRuleDerivedQuery.
 */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class CardRagMetricsContractTest {

    private static final String SYSTEM_A = "card-rag-system-a";
    private static final String SYSTEM_B = "card-rag-system-b";
    private static final Instant NOW = Instant.parse("2026-12-25T10:00:00Z");

    @Autowired
    private MetricFactRepository facts;

    private final ObjectMapper mapper = new ObjectMapper();
    private BackendMetricCatalog catalog;
    private OtlpParserService parser;
    private SqlMetricQueryAdapter sql;
    private RecordingRuleDerivedQuery derived;
    private MetricRejectionLedger rejectionLedger;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        SystemDirectory directory = mock(SystemDirectory.class);
        when(directory.systems()).thenReturn(List.of(
                new RegisteredSystem(SYSTEM_A, "legacy-default-v1", Set.of("svc-rag-a"), null, "ACTIVE"),
                new RegisteredSystem(SYSTEM_B, "legacy-default-v1", Set.of("svc-rag-b"), null, "ACTIVE")));
        when(directory.systemKeyForProducer("prod-a")).thenReturn(Optional.of(SYSTEM_A));
        when(directory.systemKeyForProducer("prod-b")).thenReturn(Optional.of(SYSTEM_B));

        rejectionLedger = MetricRejectionLedger.memoryOnly();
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
                rejectionLedger,
                new IngestMaskingPolicy(),
                false);
        derived = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator());
    }

    @Test
    void r05IngestsAndQueriesIndependentRun006Run007Run008AndQlt011Histograms() {
        Instant end = NOW.minusSeconds(30);
        Instant start = end.minusSeconds(30);

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "db.vector.client.operation", "ms", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 20.0, List.of(0L, 1L, 0L), List.of(10.0, 50.0),
                Map.of(
                        "ai.metric.id", "RUN-006",
                        "ai.metric.kind", "timer",
                        "vector_store", "elasticsearch",
                        "index", "vector_idx_a",
                        "top_k", "10",
                        "query_type", "knn"));

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "ai.agent.rag.rerank.duration", "ms", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 50.0, List.of(0L, 1L, 0L), List.of(25.0, 100.0),
                Map.of(
                        "ai.metric.id", "RUN-007",
                        "ai.metric.kind", "timer",
                        "rerank_model", "rerank-v1",
                        "top_k", "5",
                        "candidate_count", "10"));

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "ai.agent.rag.retrieval.total.duration", "ms", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 135.0, List.of(0L, 1L, 0L), List.of(100.0, 200.0),
                Map.of(
                        "ai.metric.id", "RUN-008",
                        "ai.metric.kind", "timer",
                        "top_k", "10",
                        "candidate_count", "5"));

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 1.0, List.of(0L, 1L), List.of(0.5),
                Map.of("collection", "col_primary"));

        MetricQueryResult run006 = sql.query(
                catalog.governQuery("RUN-006", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(run006.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(run006.points()).singleElement().satisfies(pt -> {
            assertThat(pt.value()).isCloseTo(20.0, within(1e-6));
            assertThat(pt.count()).isEqualTo(1.0);
            assertThat(pt.tags())
                    .containsEntry("vector_store", "elasticsearch")
                    .containsEntry("index", "vector_idx_a")
                    .containsEntry("top_k", "10")
                    .containsEntry("query_type", "knn")
                    .doesNotContainKeys("ai.metric.id", "ai.metric.kind");
        });

        MetricQueryResult run007 = sql.query(
                catalog.governQuery("RUN-007", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(run007.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(run007.points()).singleElement().satisfies(pt -> {
            assertThat(pt.value()).isCloseTo(50.0, within(1e-6));
            assertThat(pt.tags())
                    .containsEntry("rerank_model", "rerank-v1")
                    .containsEntry("top_k", "5")
                    .containsEntry("candidate_count", "10");
        });

        MetricQueryResult run008 = sql.query(
                catalog.governQuery("RUN-008", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(run008.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(run008.points()).singleElement().satisfies(pt -> {
            assertThat(pt.value()).isCloseTo(135.0, within(1e-6));
            assertThat(pt.tags())
                    .containsEntry("top_k", "10")
                    .containsEntry("candidate_count", "5");
        });

        MetricQueryResult qlt011 = sql.query(
                new MetricQuery(RagHitRateProjection.DERIVED_METRIC_ID,
                        RagHitRateProjection.DERIVED_CANONICAL_NAME, NOW, NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(qlt011.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(qlt011.points()).singleElement().satisfies(pt -> {
            assertThat(pt.value()).isCloseTo(0.0, within(1e-6));
            assertThat(pt.count()).isEqualTo(1.0);
        });
    }

    @Test
    void r06ZeroCandidateRunRecordsRun008AndZeroHitWithoutRun007() {
        Instant end = NOW.minusSeconds(30);
        Instant start = end.minusSeconds(30);

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "ai.agent.rag.retrieval.total.duration", "ms", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 45.0, List.of(1L, 0L), List.of(100.0),
                Map.of(
                        "ai.metric.id", "RUN-008",
                        "ai.metric.kind", "timer",
                        "top_k", "10",
                        "candidate_count", "0"));

        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_DELTA",
                start, end, 1, 0.0, List.of(1L, 0L), List.of(0.5),
                Map.of("collection", "col_primary"));

        MetricQueryResult run007 = sql.query(
                catalog.governQuery("RUN-007", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(run007.points()).isEmpty();

        MetricQueryResult run008 = sql.query(
                catalog.governQuery("RUN-008", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(run008.points()).singleElement().extracting(MetricPoint::value).isEqualTo(45.0);

        MetricQueryResult qlt011 = sql.query(
                new MetricQuery(RagHitRateProjection.DERIVED_METRIC_ID,
                        RagHitRateProjection.DERIVED_CANONICAL_NAME, NOW, NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(qlt011.points()).singleElement().satisfies(pt -> {
            assertThat(pt.value()).isCloseTo(1.0, within(1e-6));
            assertThat(pt.count()).isEqualTo(1.0);
        });
    }

    @Test
    void r10MergesTwoSourcesHandlesCumulativeResetRejectsUnattributedAndIsolatesBus019() {
        Instant epoch = NOW.minusSeconds(1000);

        // Unattributed sample (unregistered service / missing system_key) MUST be rejected/excluded
        ingestHistogram("unknown-system", "svc-unregistered", "prod-unknown", "inst-u", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_DELTA",
                NOW.minusSeconds(60), NOW.minusSeconds(30), 10, 10.0, List.of(0L, 10L), List.of(0.5),
                Map.of("collection", "col_unattributed"));
        assertThat(facts.findAll()).isEmpty();

        // Source 1 (col_primary): cumulative baseline 100/90 -> after reset delta 1/1 in window
        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                epoch, NOW.minusSeconds(301), 100, 90.0, List.of(10L, 90L), List.of(0.5),
                Map.of("collection", "col_primary"));
        // Reset startTimeUnixNano after window start -> new epoch contributes full 1/1
        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-1", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                NOW.minusSeconds(90), NOW.minusSeconds(30), 1, 1.0, List.of(0L, 1L), List.of(0.5),
                Map.of("collection", "col_primary"));

        // Source 2 (col_fallback): cumulative baseline 200/100 -> advances to 203/100 (window delta 3 count, 0 hits)
        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-2", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                epoch, NOW.minusSeconds(301), 200, 100.0, List.of(100L, 100L), List.of(0.5),
                Map.of("collection", "col_fallback"));
        ingestHistogram(SYSTEM_A, "svc-rag-a", "prod-a", "inst-2", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_CUMULATIVE",
                epoch, NOW.minusSeconds(30), 203, 100.0, List.of(103L, 100L), List.of(0.5),
                Map.of("collection", "col_fallback"));

        // Merged QLT-011: total count = 1 + 3 = 4, hitSum = 1 + 0 = 1, empty = 3 => 75% (0.75)
        MetricQueryResult qlt011 = sql.query(
                new MetricQuery(RagHitRateProjection.DERIVED_METRIC_ID,
                        RagHitRateProjection.DERIVED_CANONICAL_NAME, NOW, NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)));
        assertThat(qlt011.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(qlt011.points()).singleElement().satisfies(pt -> {
            assertThat(pt.count()).isCloseTo(4.0, within(1e-6));
            assertThat(pt.sum()).isCloseTo(3.0, within(1e-6));
            assertThat(pt.value()).isCloseTo(0.75, within(1e-6));
        });

        // SYSTEM_B has independent BUS-019 source ai.business.retrieval.* (1 empty / 5 total = 20%)
        // plus QLT-011 (100% empty = 1/0) -> BUS-019 MUST stay 20%, NOT double-counted or overwritten!
        ingestCounter(SYSTEM_B, "svc-rag-b", "prod-b", "ai.business.retrieval.total", 5,
                Map.of("source_type", "biz_kb"), 30);
        ingestCounter(SYSTEM_B, "svc-rag-b", "prod-b", "ai.business.retrieval.empty.total", 1,
                Map.of("source_type", "biz_kb"), 30);
        ingestHistogram(SYSTEM_B, "svc-rag-b", "prod-b", "inst-b", "bank.life.rag",
                "deepflux.rag.retrieval.hit_rate", "1", "AGGREGATION_TEMPORALITY_DELTA",
                NOW.minusSeconds(60), NOW.minusSeconds(30), 2, 0.0, List.of(2L, 0L), List.of(0.5),
                Map.of("collection", "col_sys_b"));

        MetricQueryResult bus019B = derived.evaluate(
                catalog.governQuery("BUS-019", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_B)),
                sql::query);
        assertThat(bus019B.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.2);

        MetricQueryResult qlt011B = sql.query(
                new MetricQuery(RagHitRateProjection.DERIVED_METRIC_ID,
                        RagHitRateProjection.DERIVED_CANONICAL_NAME, NOW, NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_B)));
        assertThat(qlt011B.points()).singleElement().extracting(MetricPoint::value).isEqualTo(1.0);

        // SYSTEM_A has NO ai.business.retrieval.* so BUS-019 falls back cleanly to QLT-011 (0.75)
        MetricQueryResult bus019A = derived.evaluate(
                catalog.governQuery("BUS-019", null, NOW.minusSeconds(300), NOW, "5m", Map.of())
                        .withGrantedSystemKeys(List.of(SYSTEM_A)),
                sql::query);
        assertThat(bus019A.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.75);
        assertThat(bus019A.source()).isEqualTo("sql-derived:QLT-011");
    }

    private void ingestHistogram(
            String systemKey, String serviceName, String producerId, String instanceId, String scopeName,
            String metricName, String unit, String temporality,
            Instant start, Instant end, long count, double sum,
            List<Long> bucketCounts, List<Double> explicitBounds,
            Map<String, String> attrs) {
        Map<String, Object> dp = new LinkedHashMap<>();
        dp.put("startTimeUnixNano", nanos(start));
        dp.put("timeUnixNano", nanos(end));
        dp.put("count", Long.toString(count));
        dp.put("sum", sum);
        dp.put("bucketCounts", bucketCounts);
        dp.put("explicitBounds", explicitBounds);
        dp.put("attributes", toAttrList(attrs));

        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", serviceName),
                                attr("service.instance.id", instanceId),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", scopeName, "version", "1.0"),
                                "metrics", List.of(Map.of(
                                        "name", metricName,
                                        "unit", unit,
                                        "histogram", Map.of(
                                                "aggregationTemporality", temporality,
                                                "dataPoints", List.of(dp)))))))));
        parser.parseMetrics(mapper.convertValue(payload, OtlpMetricPayload.class));
    }

    private void ingestCounter(
            String systemKey, String serviceName, String producerId, String name, long value,
            Map<String, String> attrs, int secondsAgo) {
        Instant end = NOW.minusSeconds(secondsAgo);
        Instant start = end.minusSeconds(30);
        Map<String, Object> payload = Map.of(
                "resourceMetrics", List.of(Map.of(
                        "resource", Map.of("attributes", List.of(
                                attr("system_key", systemKey),
                                attr("service.name", serviceName),
                                attr("producer.id", producerId))),
                        "scopeMetrics", List.of(Map.of(
                                "scope", Map.of("name", "business.retrieval", "version", "1.0"),
                                "metrics", List.of(Map.of(
                                        "name", name,
                                        "unit", "1",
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

    private List<Map<String, Object>> toAttrList(Map<String, String> attrs) {
        return attrs.entrySet().stream()
                .map(e -> attr(e.getKey(), e.getValue()))
                .toList();
    }

    private Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private String nanos(Instant instant) {
        return Long.toString(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
    }
}
