package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.SystemResolution;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Actual source counters through OTLP mapping and the durable H2 metric_fact path. */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class RawLlmLifecycleMetricFactTest {
    private static final String SYSTEM = "raw-lifecycle-system";
    private static final Instant START = Instant.parse("2026-10-15T03:20:00Z");
    private static final Instant END = Instant.parse("2026-10-15T03:21:00Z");

    @Autowired MetricFactRepository facts;
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> rejections = new ArrayList<>();
    private OtlpParserService parser;
    private SqlMetricQueryAdapter sql;

    @BeforeEach
    void setUp() {
        var resolver = mock(SystemResolver.class);
        when(resolver.resolveResource(any(), any())).thenAnswer(invocation -> {
            Map<String, String> attributes = invocation.getArgument(1);
            return SystemResolution.matched(attributes.get("system.code"));
        });
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        sql = new SqlMetricQueryAdapter(facts, mapper,
                java.time.Clock.fixed(END, java.time.ZoneOffset.UTC), java.time.Duration.ofMinutes(10));
        MetricRejectionLedger ledger = new MetricRejectionLedger(null, 2048) {
            @Override
            public void record(String systemKey, String name, String reason, Throwable cause) {
                rejections.add(reason + ":" + (cause == null ? "" : cause.getMessage()));
                super.record(systemKey, name, reason, cause);
            }
        };
        parser = new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class),
                mock(SpanRepository.class), mock(LogRepository.class), mapper, sql, catalog,
                mock(MetricCompatibilityGuard.class), false, resolver, null,
                new SemanticMappingRepository(catalog), ledger,
                new IngestMaskingPolicy(), false);
    }

    @Test
    void exactLegacyCountersPersistPrivateFactsWithBoundedTagsAndReplayIdempotency() {
        OtlpMetricPayload payload = payload();

        assertThat(parser.parseMetrics(payload)).isEqualTo(2);
        assertThat(parser.parseMetrics(payload)).isEqualTo(2);

        assertThat(rejections).isEmpty();
        assertThat(facts.findAll()).hasSize(2);
        assertThat(facts.findAll()).anySatisfy(fact -> {
            assertThat(fact.getSystemKey()).isEqualTo(SYSTEM);
            assertThat(fact.getMetricId()).isEqualTo(LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID);
            assertThat(fact.getCanonicalName()).isEqualTo(LlmLifecycleProjection.RAW_CALL_STARTED_NAME);
            assertThat(fact.getInstrument()).isEqualTo(MetricInstrument.COUNTER);
            assertThat(fact.getTemporality()).isEqualTo(MetricAggregationTemporality.CUMULATIVE);
            assertThat(fact.getValue()).isEqualTo(3.0);
            assertThat(fact.getTagsJson()).contains("model", "gpt-test").doesNotContain("user.email", "private@example.test");
            assertThat(fact.getSource()).isEqualTo("otlp-map-2026-10-15.1");
            assertThat(fact.getSourceSeriesKey()).hasSize(64);
        });
        assertThat(facts.findAll()).anySatisfy(fact -> {
            assertThat(fact.getSystemKey()).isEqualTo(SYSTEM);
            assertThat(fact.getMetricId()).isEqualTo(LlmLifecycleProjection.RAW_CALL_FAILED_METRIC_ID);
            assertThat(fact.getCanonicalName()).isEqualTo(LlmLifecycleProjection.RAW_CALL_FAILED_NAME);
            assertThat(fact.getInstrument()).isEqualTo(MetricInstrument.COUNTER);
            assertThat(fact.getTemporality()).isEqualTo(MetricAggregationTemporality.DELTA);
            assertThat(fact.getValue()).isEqualTo(1.0);
            assertThat(fact.getTagsJson()).contains("model", "gpt-test", "error_type", "TimeoutException")
                    .doesNotContain("user.email", "private@example.test");
            assertThat(fact.getSource()).isEqualTo("otlp-map-2026-10-15.1");
            assertThat(fact.getSourceSeriesKey()).hasSize(64);
        });
    }

    @Test
    void privateRawOperandQueryUsesResolvedSystemGrantWithoutCatalogPublication() {
        parser.parseMetrics(payload(SYSTEM));
        parser.parseMetrics(payload("other-lifecycle-system"));
        MetricQuery query = new MetricQuery(
                LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID,
                LlmLifecycleProjection.RAW_CALL_STARTED_NAME,
                START, END, "1m", Map.of()).withGrantedSystemKeys(List.of(SYSTEM));

        MetricQueryResult result = sql.query(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql-private-raw");
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(3.0);
            assertThat(point.tags()).containsEntry("model", "gpt-test");
            assertThat(point.systemKey()).isEqualTo(SYSTEM);
        });
        assertThat(new BackendMetricCatalog().listCatalog())
                .extracting(BackendMetricCatalog.MetricCatalogEntry::metricId)
                .doesNotContain(LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID,
                        LlmLifecycleProjection.RAW_CALL_FAILED_METRIC_ID);
    }

    @Test
    void rel018UsesOnlyPersistedStartedAndFailedCounterOperands() {
        parser.parseMetrics(payload(SYSTEM));
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery target = catalog.governQuery("REL-018", null,
                        END.minusSeconds(300), END, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));

        MetricQueryResult result = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator())
                .evaluate(target, sql::query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql-derived:private-raw");
        assertThat(result.points()).singleElement().satisfies(point ->
                assertThat(point.value()).isCloseTo(
                        1.0 / 3.0, org.assertj.core.api.Assertions.within(0.0000001)));
    }

    @Test
    void rawCumulativeCounterResetStartsANewDeltaAndRemainsQueryable() {
        // H2 TIMESTAMP WITH TIME ZONE persists at microsecond precision. Keep the
        // query bounds at that same precision so a rounded-up latest point cannot
        // fall just outside the inclusive upper boundary.
        Instant now = END;
        Instant epoch = now.minusSeconds(900);
        Instant firstEnd = now.minusSeconds(120);
        Instant secondEnd = now.minusSeconds(60);
        parser.parseMetrics(payload(SYSTEM, epoch, firstEnd, "3", "0", 2, 1));
        parser.parseMetrics(payload(SYSTEM, epoch, secondEnd, "1", "0", 2, 1));
        assertThat(rejections).as("raw counter ingestion rejections").isEmpty();
        assertThat(facts.findAll()).as("persisted raw counter samples").hasSize(4);
        assertThat(facts.findAll().stream()
                .filter(fact -> LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID.equals(fact.getMetricId()))
                .map(com.observability.model.MetricFact::getValue).toList())
                .containsExactlyInAnyOrder(3.0, 1.0);
        MetricQuery query = new MetricQuery(LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID,
                LlmLifecycleProjection.RAW_CALL_STARTED_NAME,
                secondEnd.minusSeconds(300), secondEnd, "5m", Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));

        MetricQueryResult result = sql.query(query);

        assertThat(result.status()).as("query=%s facts=%s", result, facts.findAll())
                .isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).filteredOn(MetricPoint::hasObservation).singleElement().satisfies(point ->
                assertThat(point.value()).isEqualTo(1.0));
        assertThat(result.points()).anySatisfy(point -> assertThat(point.hasObservation()).isFalse());
    }

    @Test
    void persistedPrivateOperandsBecomeStaleAfterTheUnchangedFreshnessBudget() {
        parser.parseMetrics(payload(SYSTEM));
        var later = new SqlMetricQueryAdapter(facts, mapper,
                java.time.Clock.fixed(END.plusSeconds(661), java.time.ZoneOffset.UTC), java.time.Duration.ofMinutes(10));
        MetricQuery query = new MetricQuery(LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID,
                LlmLifecycleProjection.RAW_CALL_STARTED_NAME, START, END, "1m", Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));
        MetricQueryResult result = later.query(query);
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.points()).isNotEmpty();
    }

    @Test
    void nonMonotonicOtlpSumCountersAreRejectedWithoutFacts() {
        // 1. Negative group: non-monotonic OTLP Sum counters must be rejected with 0 facts and no raw exception/value leakage (265e45fc).
        OtlpMetricPayload nonMonotonic = payload();
        nonMonotonic.getResourceMetrics().get(0).getScopeMetrics().get(0).getMetrics()
                .forEach(metric -> metric.getSum().setMonotonic(false));

        parser.parseMetrics(nonMonotonic);

        assertThat(facts.findAll()).isEmpty();
        assertThat(rejections).hasSize(2).allSatisfy(entry -> {
            // 265e45fc intentionally passes cause=null to MetricRejectionLedger.record so raw attribute/unit text never leaks.
            // Note: OtlpParserService.reasonOf currently classifies non-monotonic Sum IllegalArgumentException under NAME_MISMATCH
            // (reported separately to 04 for classification contract review; production OtlpParserService is outside M1.4-R2 whitelist).
            assertThat(entry).endsWith(":");
            assertThat(entry).doesNotContain("private@example.test", "user.email", "gpt-test", "TimeoutException");
            assertThat(entry.substring(0, entry.indexOf(':'))).isEqualTo("NAME_MISMATCH");
        });

        // 2. Positive control: identical payload with monotonic=true is accepted and persists both facts with 0 additional rejections.
        OtlpMetricPayload monotonic = payload();
        assertThat(parser.parseMetrics(monotonic)).isEqualTo(2);
        assertThat(facts.findAll()).hasSize(2);
        assertThat(rejections).hasSize(2);
    }

    @Test
    void persistedCounterFactsRemainVisibleAsStaleInsteadOfBeingReplacedBySpans() {
        Instant staleEnd = END.minusSeconds(3600);
        Instant staleStart = staleEnd.minusSeconds(60);
        parser.parseMetrics(payload(SYSTEM, staleStart, staleEnd));
        assertThat(rejections).isEmpty();
        assertThat(facts.findAll()).hasSize(2);
        assertThat(facts.findAll().stream()
                .filter(fact -> LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID.equals(fact.getMetricId()))
                .map(com.observability.model.MetricFact::getWindowEnd).toList())
                .containsExactly(staleEnd);
        MetricQuery query = new MetricQuery(LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID,
                LlmLifecycleProjection.RAW_CALL_STARTED_NAME,
                staleStart, staleEnd, "1m", Map.of()).withGrantedSystemKeys(List.of(SYSTEM));
        assertThat(facts.findByMetricIdAndSystemKeyInAndWindowEndBetweenOrderByWindowEndAsc(
                LlmLifecycleProjection.RAW_CALL_STARTED_METRIC_ID, List.of(SYSTEM),
                staleStart.minusSeconds(120), staleEnd)).hasSize(1);

        MetricQueryResult result = sql.query(query);

        assertThat(result.source()).isEqualTo("sql-private-raw");
        assertThat(result.points()).as("stale query result: %s", result).isNotEmpty();
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.points()).singleElement().satisfies(point ->
                assertThat(point.value()).isEqualTo(3.0));
    }

    @Test
    void firstPositiveCumulativeFailureWithKnownInWindowStartIsIncluded() {
        parser.parseMetrics(payload(SYSTEM, START, END, "3", "1", 2, 2));
        assertThat(rel018(Map.of()).points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(1.0 / 3.0);
            assertThat(point.count()).isEqualTo(3d);
        });
    }

    @Test
    void unknownCumulativeFailureNeverBecomesZeroEvenWithKnownStarts() {
        parser.parseMetrics(payload(SYSTEM, Instant.EPOCH, END, "3", "1", 1, 2));
        MetricQueryResult result = rel018(Map.of());
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.source()).endsWith("incomplete-window");
        assertThat(result.points()).isEmpty();
    }

    @Test
    void aKnownBaselineProvidesExactFailureDeltaForAnOlderEpoch() {
        Instant epoch = END.minusSeconds(3600);
        parser.parseMetrics(payload(SYSTEM, epoch, END.minusSeconds(300), "17", "8", 2, 2));
        parser.parseMetrics(payload(SYSTEM, epoch, END, "20", "9", 2, 2));
        assertThat(rel018(Map.of()).points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(1.0 / 3.0);
            assertThat(point.count()).isEqualTo(3d);
        });
    }

    @Test
    void authorizedTotalIncludesIndexAndOnlineAndExposesUnknownForLegacyDimensions() {
        parser.parseMetrics(payload(SYSTEM, START, END, "3", "1", 1, 1));
        parser.parseMetrics(typed(payload(SYSTEM, START, END, "2", "1", 1, 1), "EMBEDDING", "INDEX"));
        parser.parseMetrics(typed(payload(SYSTEM, START, END, "5", "1", 1, 1), "RECOMMENDATION", "ONLINE"));
        parser.parseMetrics(typed(payload("other", START, END, "1", "1", 1, 1), "RERANK", "ONLINE"));
        assertThat(rel018(Map.of()).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isEqualTo(3d / 10d));
        assertThat(rel018(Map.of("invocation_scene", "INDEX", "error_type", "TimeoutException")).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isEqualTo(1d / 2d));
        assertThat(rel018(Map.of("model_kind", "RECOMMENDATION")).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isEqualTo(1d / 5d));
        assertThat(rel018(Map.of("model_kind", "UNKNOWN")).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isEqualTo(1d / 3d));
        assertThat(rel018(Map.of("model_kind", "GENERATION")).status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(rel018(Map.of("error_type", "DifferentError")).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isZero());
    }

    private static OtlpMetricPayload typed(OtlpMetricPayload payload, String kind, String scene) {
        payload.getResourceMetrics().get(0).getScopeMetrics().get(0).getMetrics().forEach(metric ->
                metric.getSum().getDataPoints().forEach(point -> {
                    List<OtlpMetricPayload.Attribute> tags = new ArrayList<>(point.getAttributes());
                    tags.add(attribute("model_kind", kind));
                    tags.add(attribute("invocation_scene", scene));
                    point.setAttributes(tags);
                }));
        return payload;
    }

    private static OtlpMetricPayload.Attribute attribute(String key, String text) {
        var attr = new OtlpMetricPayload.Attribute();
        attr.setKey(key);
        var value = new OtlpMetricPayload.Value();
        value.setStringValue(text);
        attr.setValue(value);
        return attr;
    }

    private MetricQueryResult rel018(Map<String, String> tags) {
        var catalog = new BackendMetricCatalog();
        var target = catalog.governQuery("REL-018", null, END.minusSeconds(300), END, "5m", tags)
                .withGrantedSystemKeys(List.of(SYSTEM));
        return new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator()).evaluate(target, sql::query);
    }

    private OtlpMetricPayload payload() {
        return payload(SYSTEM);
    }

    private OtlpMetricPayload payload(String systemKey) {
        return payload(systemKey, START, END);
    }

    private OtlpMetricPayload payload(String systemKey, Instant start, Instant end) {
        return payload(systemKey, start, end, "3", "1", 2, 1);
    }

    private OtlpMetricPayload payload(String systemKey, Instant start, Instant end,
                                      String startedValue, String failedValue,
                                      int startedTemporality, int failedTemporality) {
        Map<String, Object> resource = Map.of("attributes", List.of(
                attr("system.code", systemKey), attr("service.name", "spring-ai-demo"),
                attr("service.instance.id", "instance-1")));
        Map<String, Object> started = Map.of("name", LlmLifecycleProjection.RAW_CALL_STARTED_NAME,
                "unit", "1", "sum", Map.of("aggregationTemporality", startedTemporality, "isMonotonic", true,
                        "dataPoints", List.of(Map.of("attributes", List.of(
                                        attr("model", "gpt-test"), attr("user.email", "private@example.test")),
                                "startTimeUnixNano", nanos(start), "timeUnixNano", nanos(end), "asInt", startedValue))));
        Map<String, Object> failed = Map.of("name", LlmLifecycleProjection.RAW_CALL_FAILED_NAME,
                "unit", "1", "sum", Map.of("aggregationTemporality", failedTemporality, "isMonotonic", true,
                        "dataPoints", List.of(Map.of("attributes", List.of(
                                        attr("model", "gpt-test"), attr("error_type", "TimeoutException"),
                                        attr("user.email", "private@example.test")),
                                "startTimeUnixNano", nanos(start), "timeUnixNano", nanos(end), "asInt", failedValue))));
        return mapper.convertValue(Map.of("resourceMetrics", List.of(Map.of("resource", resource,
                "scopeMetrics", List.of(Map.of("scope", Map.of("name", "mobile-bank-agent", "version", "1"),
                        "metrics", List.of(started, failed)))))), OtlpMetricPayload.class);
    }

    private static Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }

    private static String nanos(Instant at) {
        return Long.toString(at.getEpochSecond() * 1_000_000_000L + at.getNano());
    }
}
