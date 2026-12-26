package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.OtlpMetricPayload;
import com.observability.repository.*;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;

/** Actual parser -> SQL; channel and resource instance must not become query labels. */
@DataJpaTest(showSql = false, properties = {"spring.jpa.hibernate.ddl-auto=create-drop"})
class OtlpSourceSeriesIsolationTest {
    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");
    @Autowired MetricFactRepository repository;
    final ObjectMapper mapper = new ObjectMapper();
    SqlMetricQueryAdapter sql;
    OtlpParserService parser;

    @BeforeEach void init() {
        sql = new SqlMetricQueryAdapter(repository, mapper, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(10));
        parser = new OtlpParserService(mock(RedisMetricsService.class), mock(MetricsAggRepository.class),
                mock(SpanRepository.class), mock(LogRepository.class), mapper, sql,
                new BackendMetricCatalog(), mock(MetricCompatibilityGuard.class), false,
                com.observability.support.RegisteredOtlpFixture.resolver("fixture"), null,
                new com.observability.metrics.catalog.SemanticMappingRepository(new BackendMetricCatalog()),
                com.observability.metrics.MetricRejectionLedger.memoryOnly(), new com.observability.ingest.IngestMaskingPolicy(), false);
    }

    @Test void isolatedPointDistinguishesRealVersionsButNotProtoDefaults() throws Exception {
        org.springframework.test.util.ReflectionTestUtils.setField(parser,"fixedAdmission",true);
        org.springframework.test.util.ReflectionTestUtils.setField(sql,"fixedAdmission",true);
        for (String version : new String[]{null,"","1","2"}) {
            var body = counterPayload("a","instance","scope",NOW.minusSeconds(100),NOW.minusSeconds(30),1);
            body.getResourceMetrics().get(0).getScopeMetrics().get(0).getScope().setVersion(version);
            parser.parseMetrics(body);
        }
        assertThat(repository.count()).isEqualTo(3);
        counter("a","instance","scope",NOW.minusSeconds(100),NOW.minusSeconds(30),19);
        assertThat(repository.count()).isEqualTo(3);
        assertThat(repository.findAll()).allMatch(f -> f.getValue() == 1d);
    }

    @Test void sameTimeSameValueDifferentRawAttributesAreDistinctButRetryIsNot() throws Exception {
        counter("a", "instance", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        counter("b", "instance", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        counter("a", "instance", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        assertThat(repository.count()).isEqualTo(2);
        assertThat(point("RUN-011", "gen_ai.client.token.usage").value()).isEqualTo(2);
        assertThat(point("RUN-011", "gen_ai.client.token.usage").tags())
                .containsOnlyKeys("model", "gen_ai.token.type");
    }

    @Test void repeatedCumulativeExportsDoNotMultiplyProjectedSeries() throws Exception {
        for (int offset : List.of(90, 60, 30)) {
            counter("a", "instance", "scope", NOW.minusSeconds(200), NOW.minusSeconds(offset), 2);
            counter("b", "instance", "scope", NOW.minusSeconds(199), NOW.minusSeconds(offset), 5);
        }
        assertThat(point("RUN-011", "gen_ai.client.token.usage").value()).isEqualTo(7);
    }

    @Test void baselineAndResetAreIndependentPerOriginalSeries() throws Exception {
        counter("a", "instance", "scope", NOW.minusSeconds(1000), NOW.minusSeconds(301), 100);
        counter("b", "instance", "scope", NOW.minusSeconds(1000), NOW.minusSeconds(301), 200);
        counter("a", "instance", "scope", NOW.minusSeconds(1000), NOW.minusSeconds(100), 105);
        counter("b", "instance", "scope", NOW.minusSeconds(1000), NOW.minusSeconds(100), 210);
        counter("a", "instance", "scope", NOW.minusSeconds(50), NOW.minusSeconds(40), 2);
        counter("b", "instance", "scope", NOW.minusSeconds(1000), NOW.minusSeconds(40), 213);
        assertThat(point("RUN-011", "gen_ai.client.token.usage").value()).isEqualTo(20);
    }

    @Test void identicalPointAttributesOnDifferentResourcesAndScopesDoNotCollapse() throws Exception {
        counter("a", "one", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        counter("a", "two", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        counter("a", "two", "different-scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        assertThat(repository.count()).isEqualTo(3);
        assertThat(point("RUN-011", "gen_ai.client.token.usage").value()).isEqualTo(3);
    }

    @Test void histogramDifferencesAreCombinedBeforeMeanAndPercentiles() throws Exception {
        for (int offset : List.of(90, 60, 30)) {
            histogram("a", NOW.minusSeconds(200), NOW.minusSeconds(offset), 1, .05, List.of(1, 0, 0));
            histogram("b", NOW.minusSeconds(199), NOW.minusSeconds(offset), 1, .4, List.of(0, 1, 0));
        }
        MetricPoint point = point("RUN-005", "gen_ai.client.operation.duration");
        assertThat(point.count()).isEqualTo(2);
        assertThat(point.sum()).isCloseTo(450, within(.000001));
        assertThat(point.value()).isCloseTo(225, within(.000001));
        assertThat(point.p50()).isCloseTo(100, within(.000001));
        assertThat(point.p95()).isCloseTo(460, within(.000001));
    }

    @Test void attributeOrderDoesNotCreateANewSeriesOrBypassIdempotence() throws Exception {
        var payload = counterPayload("a", "instance", "scope", NOW.minusSeconds(100), NOW.minusSeconds(30), 1);
        parser.parseMetrics(payload);
        var attrs = payload.getResourceMetrics().get(0).getScopeMetrics().get(0)
                .getMetrics().get(0).getSum().getDataPoints().get(0).getAttributes();
        java.util.Collections.reverse(attrs);
        java.util.Collections.reverse(payload.getResourceMetrics().get(0).getResource().getAttributes());
        parser.parseMetrics(payload);
        assertThat(repository.count()).isEqualTo(1);
    }

    @Test void legacyNullAndKeyedCumulativeWindowsAreRefusedInsteadOfDoubleCounted() throws Exception {
        Instant end = NOW.minusSeconds(30);
        sql.ingest(MetricObservation.createRaw("RUN-011", "gen_ai.client.token.usage", NOW.minusSeconds(100), end,
                "raw", 1.0, null, null, null, null, null, List.of(), List.of(),
                Map.of("model", "model", "gen_ai.token.type", "input"), MetricInstrument.COUNTER,
                MetricAggregationTemporality.CUMULATIVE, "otlp", MetricDataStatus.FRESH, end).withSystemKey("mbank-demo"));
        counter("a", "instance", "scope", NOW.minusSeconds(100), end, 1);
        var result = sql.query(new MetricQuery("RUN-011", "gen_ai.client.token.usage", NOW, NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of("mbank-demo")));
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.source()).isEqualTo("sql-source-series-cutover");
        assertThat(result.points()).isEmpty();
        // No historical guesses/deletes. Later windows with only a keyed increase recover.
        assertThat(repository.count()).isEqualTo(2);
        counter("a", "instance", "scope", NOW.minusSeconds(100), NOW.plusSeconds(330), 3);
        var later = sql.query(new MetricQuery("RUN-011", "gen_ai.client.token.usage", NOW.plusSeconds(330),
                NOW.plusSeconds(330), "5m", Map.of()).withGrantedSystemKeys(List.of("mbank-demo")));
        assertThat(later.points()).singleElement().extracting(MetricPoint::value).isEqualTo(2.0);
    }

    private MetricPoint point(String id, String name) {
        return sql.query(new MetricQuery(id, name, NOW, NOW, "5m", Map.of())
                .withGrantedSystemKeys(List.of("mbank-demo"))).points().get(0);
    }
    private void counter(String channel, String instance, String scope, Instant epoch, Instant end, int count) throws Exception {
        parser.parseMetrics(counterPayload(channel, instance, scope, epoch, end, count));
    }
    private OtlpMetricPayload counterPayload(String channel, String instance, String scope, Instant epoch, Instant end, int count) throws Exception {
        return payload(channel, instance, scope, "gen_ai.client.token.usage", "{token}",
                Map.of("sum", Map.of("aggregationTemporality", 2, "dataPoints", List.of(Map.of(
                        "attributes", attrs(channel, true), "startTimeUnixNano", nanos(epoch),
                        "timeUnixNano", nanos(end), "asInt", Integer.toString(count))))));
    }
    private void histogram(String channel, Instant epoch, Instant end, int count, double sum, List<Integer> buckets) throws Exception {
        parser.parseMetrics(payload(channel, "instance", "scope", "gen_ai.client.operation.duration", "s",
                Map.of("histogram", Map.of("aggregationTemporality", 2, "dataPoints", List.of(Map.of(
                        "attributes", attrs(channel, false), "startTimeUnixNano", nanos(epoch), "timeUnixNano", nanos(end),
                        "count", Integer.toString(count), "sum", sum, "bucketCounts", buckets, "explicitBounds", List.of(.1, .5)))))));
    }
    private OtlpMetricPayload payload(String channel, String instance, String scope, String name, String unit, Map<String, Object> instrument) throws Exception {
        var metric = new java.util.LinkedHashMap<String, Object>(instrument);
        metric.put("name", name); metric.put("unit", unit);
        return mapper.convertValue(Map.of("resourceMetrics", List.of(Map.of(
                "resource", Map.of("attributes", List.of(attr("service.name", "fixture"), attr("service.instance.id", instance))),
                "scopeMetrics", List.of(Map.of("scope", Map.of("name", scope, "version", "1"), "metrics", List.of(metric)))))), OtlpMetricPayload.class);
    }
    private List<Map<String, Object>> attrs(String channel, boolean token) {
        var result = new java.util.ArrayList<Map<String, Object>>();
        result.add(attr("model", "model")); result.add(attr("jiuwenclaw.channel.id", channel));
        if (token) result.add(attr("gen_ai.token.type", "input"));
        return result;
    }
    private Map<String, Object> attr(String key, String value) { return Map.of("key", key, "value", Map.of("stringValue", value)); }
    private String nanos(Instant time) { return Long.toString(time.getEpochSecond() * 1_000_000_000L + time.getNano()); }
}
