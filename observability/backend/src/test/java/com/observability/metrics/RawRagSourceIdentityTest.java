package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.repository.*;
import com.observability.service.OtlpParserService;
import com.observability.service.RedisMetricsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.*;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Independent audit P1: actual OTLP parser -> H2 -> governed derived read. */
@DataJpaTest(showSql = false, properties = "spring.jpa.hibernate.ddl-auto=create-drop")
class RawRagSourceIdentityTest {
    private static final Instant NOW = Instant.parse("2026-10-09T08:00:00Z");
    @Autowired MetricFactRepository facts;
    final ObjectMapper mapper = new ObjectMapper();
    SqlMetricQueryAdapter sql;
    OtlpParserService parser;

    @BeforeEach void setup() {
        sql = new SqlMetricQueryAdapter(facts, mapper, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10));
        var resolver = mock(SystemResolver.class);
        when(resolver.resolveResource(any(), any())).thenAnswer(invocation -> {
            Map<String, String> attrs = invocation.getArgument(1);
            return SystemResolution.matched(attrs.get("system.code"));
        });
        var catalog = new BackendMetricCatalog();
        parser = new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class),
                mock(SpanRepository.class), mock(LogRepository.class), mapper, sql, catalog,
                mock(MetricCompatibilityGuard.class), false, resolver, null,
                new SemanticMappingRepository(catalog), MetricRejectionLedger.memoryOnly(),
                new IngestMaskingPolicy(), false);
    }

    @Test void rawRagUsesResolvedSystemAndDoesNotLeakIntoDemo() throws Exception {
        emit("other-system", "one", "scope", "a", NOW.minusSeconds(100), NOW.minusSeconds(30), 2, 1, 2);
        assertThat(facts.findAll()).singleElement().satisfies(fact -> {
            assertThat(fact.getSystemKey()).isEqualTo("other-system");
            assertThat(fact.getSourceSeriesKey()).isNotBlank();
            assertThat(fact.getTagsJson()).doesNotContain("private.channel", "service.instance.id");
        });
        assertThat(query("mbank-demo", NOW).points()).isEmpty();
        assertThat(query("other-system", NOW).points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(.5);
            assertThat(point.count()).isEqualTo(2);
            assertThat(point.sum()).isEqualTo(1);
        });
    }

    @Test void resourcesScopesAndOriginalAttributesAreDistinctButRetriesAreNot() throws Exception {
        for (var source : List.of(List.of("one", "scope", "a"), List.of("two", "scope", "a"),
                List.of("two", "scope2", "a"), List.of("two", "scope2", "b"))) {
            emit("mbank-demo", source.get(0), source.get(1), source.get(2), NOW.minusSeconds(100),
                    NOW.minusSeconds(30), 2, 1, 2);
        }
        emit("mbank-demo", "two", "scope2", "b", NOW.minusSeconds(100), NOW.minusSeconds(30), 2, 1, 2);
        assertThat(facts.count()).isEqualTo(4);
        assertThat(facts.findAll()).extracting(fact -> fact.getSourceSeriesKey()).doesNotHaveDuplicates();
        assertThat(query("mbank-demo", NOW).points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(8);
            assertThat(point.sum()).isEqualTo(4);
        });
    }

    @Test void cumulativeBaselinesAndResetStayIndependentBeforeDerivingRate() throws Exception {
        Instant epoch = NOW.minusSeconds(1000);
        emit("mbank-demo", "one", "scope", "a", epoch, NOW.minusSeconds(301), 100, 90, 2);
        emit("mbank-demo", "two", "scope", "a", epoch, NOW.minusSeconds(301), 200, 100, 2);
        for (int offset : List.of(100, 70)) {
            emit("mbank-demo", "one", "scope", "a", epoch, NOW.minusSeconds(offset), 105, 94, 2);
            emit("mbank-demo", "two", "scope", "a", epoch, NOW.minusSeconds(offset), 210, 105, 2);
        }
        emit("mbank-demo", "one", "scope", "a", NOW.minusSeconds(50), NOW.minusSeconds(40), 2, 1, 2);
        emit("mbank-demo", "two", "scope", "a", epoch, NOW.minusSeconds(40), 213, 107, 2);
        assertThat(query("mbank-demo", NOW).points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(20);
            assertThat(point.sum()).isEqualTo(8);
            assertThat(point.value()).isCloseTo(.4, within(.0000001));
        });
    }

    @Test void mixedLegacyAndKeyedCumulativeWindowsRefuseThenRecoverWithoutRewritingHistory() throws Exception {
        Instant end = NOW.minusSeconds(30);
        sql.ingest(MetricObservation.createRaw(RagHitRateProjection.RAW_METRIC_ID,
                RagHitRateProjection.RAW_CANONICAL_NAME, NOW.minusSeconds(100), end,
                "raw", .5, 2.0, 1.0, null, null, null, List.of(1L, 1L), List.of(.5),
                Map.of("collection", "shared"), MetricInstrument.DISTRIBUTION_SUMMARY,
                MetricAggregationTemporality.CUMULATIVE, "otlp", MetricDataStatus.FRESH, end).withSystemKey("mbank-demo"));
        emit("mbank-demo", "one", "scope", "a", NOW.minusSeconds(100), end, 2, 1, 2);
        var mixed = query("mbank-demo", NOW);
        assertThat(mixed.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(mixed.source()).isEqualTo("sql-source-series-cutover");
        assertThat(mixed.points()).isEmpty();
        assertThat(facts.count()).isEqualTo(2);
        emit("mbank-demo", "one", "scope", "a", NOW.minusSeconds(100), NOW.plusSeconds(330), 4, 2, 2);
        assertThat(query("mbank-demo", NOW.plusSeconds(330)).points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(2);
            assertThat(point.value()).isEqualTo(.5);
        });
        assertThat(facts.count()).isEqualTo(3);
    }

    @Test void deltaSamplesAreCombinedWithoutCumulativeCutoverBlocking() throws Exception {
        emit("mbank-demo", "one", "scope", "a", NOW.minusSeconds(100), NOW.minusSeconds(30), 2, 2, 1);
        emit("mbank-demo", "two", "scope", "a", NOW.minusSeconds(100), NOW.minusSeconds(30), 2, 0, 1);
        emit("other-system", "two", "scope", "a", NOW.minusSeconds(100), NOW.minusSeconds(30), 10, 0, 1);
        assertThat(query("mbank-demo", NOW).points()).singleElement().satisfies(point -> {
            assertThat(point.count()).isEqualTo(4);
            assertThat(point.value()).isEqualTo(.5);
        });
        assertThat(query("other-system", NOW).points()).singleElement()
                .extracting(MetricPoint::value).isEqualTo(1.0);
    }

    private MetricQueryResult query(String system, Instant at) {
        return sql.query(new MetricQuery(RagHitRateProjection.DERIVED_METRIC_ID,
                RagHitRateProjection.DERIVED_CANONICAL_NAME, at, at, "5m", Map.of())
                .withGrantedSystemKeys(List.of(system)));
    }

    private void emit(String system, String instance, String scope, String channel, Instant epoch,
                      Instant end, int count, double hits, int temporality) throws Exception {
        var payload = mapper.convertValue(Map.of("resourceMetrics", List.of(Map.of(
                "resource", Map.of("attributes", List.of(attr("service.name", "raw-rag-fixture"),
                        attr("system.code", system), attr("service.instance.id", instance))),
                "scopeMetrics", List.of(Map.of("scope", Map.of("name", scope, "version", "1"),
                        "metrics", List.of(Map.of("name", RagHitRateProjection.RAW_CANONICAL_NAME, "unit", "1",
                                "histogram", Map.of("aggregationTemporality", temporality,
                                        "dataPoints", List.of(Map.of("attributes", List.of(attr("collection", "shared"),
                                                        attr("private.channel", channel)), "startTimeUnixNano", nanos(epoch),
                                                "timeUnixNano", nanos(end), "count", Integer.toString(count),
                                                "sum", hits, "bucketCounts", List.of((long) (count - hits), (long) hits),
                                                "explicitBounds", List.of(.5))))))))))), OtlpMetricPayload.class);
        parser.parseMetrics(payload);
    }

    private Map<String, Object> attr(String key, String value) {
        return Map.of("key", key, "value", Map.of("stringValue", value));
    }
    private String nanos(Instant at) { return Long.toString(at.getEpochSecond() * 1_000_000_000L + at.getNano()); }
}
