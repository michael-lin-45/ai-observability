package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class TimerWindowValidityTest {
    static final Instant AT=Instant.parse("2026-11-27T00:50:00Z");
    static final String SYSTEM="mobile-bank-jiuwen-java";
    final BackendMetricCatalog catalog=new BackendMetricCatalog();

    MetricQuery query(String id) {
        return catalog.governQuery(id,null,AT.minusSeconds(300),AT,"5m",Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM));
    }
    PrometheusRangeClient.PrometheusSeries series(String id,String stat,Instant at,double value) {
        return new PrometheusRangeClient.PrometheusSeries(Map.of("metric_id",id,"window","5m","system_key",SYSTEM,"statistic",stat),
                List.of(new PrometheusRangeClient.PrometheusSample(at,value)));
    }
    PrometheusMetricQueryAdapter adapter(List<PrometheusRangeClient.PrometheusSeries> values) {
        return new PrometheusMetricQueryAdapter((p,f,t,s)->values,Clock.fixed(AT,ZoneOffset.UTC),Duration.ofMinutes(10),catalog);
    }
    @Test void originalQueryPortNullCountZeroPositiveSumDoesNotRefreshTimer() throws Exception {
        try(var in=getClass().getResourceAsStream("/timer-validity/actual-null-windows.json")) {
            var fixtures=new ObjectMapper().readTree(in);
            for(var fixture:fixtures) {
                String id=fixture.path("metricId").asText();
                var point=fixture.path("point");
                assertThat(point.path("value").isNull()).isTrue();
                var result=adapter(List.of(series(id,"count",AT,point.path("count").asDouble()),
                        series(id,"sum",AT,point.path("sum").asDouble()))).query(query(id));
                assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
                assertThat(result.points()).isEmpty(); assertThat(result.sourceUpdatedAt()).isNull();
            }
        }
    }
    @Test void allZeroIdleAndExplicitNanAreNotObservations() {
        for(double sum:List.of(0.0,6000.0)) {
            var result=adapter(List.of(series("RUN-002","count",AT,0),series("RUN-002","sum",AT,sum),
                    series("RUN-002","value",AT,Double.NaN))).query(query("RUN-002"));
            assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        }
    }
    @Test void positiveCountWithZeroDurationRemainsFresh() {
        var result=adapter(List.of(series("RUN-002","count",AT,2),series("RUN-002","sum",AT,0),
                series("RUN-002","value",AT,0))).query(query("RUN-002"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(p->{assertThat(p.value()).isZero();assertThat(p.count()).isEqualTo(2);assertThat(p.p95()).isNull();});
    }
    @Test void missingOnePercentileDoesNotInvalidateOtherRealDurationStatistics() {
        var result=adapter(List.of(series("RUN-002","count",AT,1),series("RUN-002","p95",AT,42))).query(query("RUN-002"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(p->{assertThat(p.p95()).isEqualTo(42);assertThat(p.value()).isNull();assertThat(p.p99()).isNull();});
    }
    @Test void partialValidRangeKeepsOnlyObservedPointsAndTheirFreshness() {
        Instant old=AT.minusSeconds(1200);
        var result=adapter(List.of(series("RUN-002","count",AT,0),series("RUN-002","sum",AT,6000),
                series("RUN-002","value",old,12),series("RUN-002","count",old,1))).query(query("RUN-002"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.sourceUpdatedAt()).isEqualTo(old);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(12.0);
    }
    @Test void counterAndGaugeZeroAreRealObservations() {
        for(String id:List.of("AGT-001","RUN-017")) {
            assertThat(catalog.describe(id).instrument()).isIn(MetricInstrument.COUNTER,MetricInstrument.GAUGE);
            var result=adapter(List.of(series(id,"value",AT,0))).query(query(id));
            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
        }
    }
    @Test void badTimerUsesExistingWholeSqlFallbackWithoutMixingStatistics() {
        var hot=adapter(List.of(series("RUN-002","count",AT,0),series("RUN-002","sum",AT,5921.486842105263)));
        var q=query("RUN-002"); AtomicInteger sqlCalls=new AtomicInteger();
        var expected=new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                List.of(new MetricPoint(AT,18.0,2.0,36.0,null,null,null,Map.of(),SYSTEM)),MetricDataStatus.FRESH,AT,0,"sql");
        var service=new MetricsQueryService(null,null,null,null,new ObjectMapper(),null,null,catalog,new DerivedMetricEvaluator(),new MetricThresholdEvaluator());
        ReflectionTestUtils.setField(service,"prometheusMetricQueryPort",hot);
        ReflectionTestUtils.setField(service,"sqlMetricQueryPort",(MetricQueryPort) ignored->{sqlCalls.incrementAndGet();return expected;});
        var result=service.queryGoverned(q);
        assertThat(sqlCalls.get()).isEqualTo(1); assertThat(result.source()).isEqualTo("sql-fallback");
        assertThat(result.points()).isEqualTo(expected.points());
    }
    @Test void missingSqlKeepsNoDataRatherThanManufacturingZero() {
        var hot=adapter(List.of(series("RUN-002","count",AT,0),series("RUN-002","sum",AT,9)));
        var service=new MetricsQueryService(null,null,null,null,new ObjectMapper(),null,null,catalog,new DerivedMetricEvaluator(),new MetricThresholdEvaluator());
        ReflectionTestUtils.setField(service,"prometheusMetricQueryPort",hot);
        ReflectionTestUtils.setField(service,"sqlMetricQueryPort",(MetricQueryPort) q->MetricQueryResult.noData(q,"sql"));
        var result=service.queryGoverned(query("RUN-002"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA); assertThat(result.points()).isEmpty();
    }
    @Test void originalPromInstantNaNsAreRejectedAfterExistingParserWithoutNetwork() throws Exception {
        ObjectMapper mapper=new ObjectMapper();
        try(var in=getClass().getResourceAsStream("/timer-validity/prom-vector-original.json")) {
            var original=mapper.readTree(in);
            // A declared fixture shape adaptation: original instant vector -> one-sample matrix.
            // Values/labels are unchanged; this is not a captured query_range response.
            var matrix=original.deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode)matrix.path("data")).put("resultType","matrix");
            for(var item:matrix.path("data").path("result")) {
                var obj=(com.fasterxml.jackson.databind.node.ObjectNode)item;
                var pair=obj.remove("value");obj.putArray("values").add(pair);
            }
            var client=new HttpPrometheusRangeClient(org.springframework.web.client.RestClient.builder(),mapper,
                    "http://unused.invalid",Duration.ofSeconds(1),Duration.ofSeconds(1));
            List<PrometheusRangeClient.PrometheusSeries> parsed=ReflectionTestUtils.invokeMethod(client,"parse",mapper.writeValueAsString(matrix));
            assertThat(parsed).hasSize(12);
            assertThat(parsed.stream().filter(s->s.labels().get("statistic").equals("value")).flatMap(s->s.samples().stream())).isEmpty();
            for(String id:List.of("RUN-002","RUN-003")) {
                var result=adapter(parsed).query(query(id));
                assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);assertThat(result.points()).isEmpty();
            }
        }
    }
    @Test void nonPositiveAndNonFinitePopulationsCannotPublishATimer() {
        for(double count:List.of(0.0,-1.0,Double.NaN,Double.POSITIVE_INFINITY)) {
            var result=adapter(List.of(series("RUN-002","count",AT,count),series("RUN-002","value",AT,0))).query(query("RUN-002"));
            assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        }
    }
    @Test void legacyValueOnlyTimerRemainsFreshWithoutSyntheticPopulation() {
        var result=adapter(List.of(series("RUN-005","value",AT,0))).query(query("RUN-005"));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(p->{assertThat(p.value()).isZero();assertThat(p.count()).isNull();assertThat(p.sum()).isNull();});
    }
}
