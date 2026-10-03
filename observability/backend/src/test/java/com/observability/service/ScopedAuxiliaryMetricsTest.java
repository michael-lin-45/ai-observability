package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.*;
import com.observability.security.SystemQueryScope;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

class ScopedAuxiliaryMetricsTest {
    @Test
    void trendDoesNotCallAnInputOnlyBucketTotalTokens() {
        var spans=org.mockito.Mockito.mock(com.observability.repository.SpanRepository.class);
        org.mockito.Mockito.when(spans.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(
                org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(List.of());
        var adapter=new ScopedAuxiliaryMetrics(q -> "RUN-011".equals(q.metricId())
                ? new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),List.of(new MetricPoint(
                    Instant.now().minusSeconds(600),10.0,null,null,null,null,null,Map.of(),"a")),MetricDataStatus.FRESH,
                    Instant.now(),0,"fixture") : MetricQueryResult.noData(q,"fixture"),new BackendMetricCatalog(),new ObjectMapper());
        var service=new MetricsQueryService(null,null,null,spans,new ObjectMapper(),null,null);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"scopedAuxiliaryMetrics",adapter);
        assertThat(service.getTrend(1,new SystemQueryScope(null,Set.of("a"))).getTokens()).containsOnlyNulls();
    }
    @Test
    void aWaitingCatalogMetricDoesNotConsumeHistoricalSourceFacts() {
        var at=Instant.parse("2026-10-03T06:00:00Z");
        var adapter=new ScopedAuxiliaryMetrics(q -> new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                List.of(new MetricPoint(at,999.0,null,null,null,null,null,Map.of(),"a")),MetricDataStatus.FRESH,at,0,"fixture"),
                new BackendMetricCatalog(),new ObjectMapper());
        var result=adapter.query("GOV-016",at.minusSeconds(300),at,"5m",new SystemQueryScope(null,Set.of("a")));
        assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void tokenPresentationKeepsAStaleSourceStateAndDoesNotInventMissingOutput() {
        var at=Instant.parse("2026-10-03T06:00:00Z");
        var mapper=new ObjectMapper();
        var adapter=new ScopedAuxiliaryMetrics(q -> "RUN-011".equals(q.metricId())
                ? new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                List.of(new MetricPoint(at,10.0,null,null,null,null,null,Map.of("model","m"),"a")),MetricDataStatus.STALE,at,700,"fixture")
                : MetricQueryResult.noData(q,"fixture"),new BackendMetricCatalog(),mapper);
        var service=new TokenCostService(null,null,null,mapper);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"scopedMetrics",adapter);
        var result=service.getTrend(at.minusSeconds(300),at,"model",new SystemQueryScope(null,Set.of("a")));
        assertThat(result.get("sourceStatus")).isEqualTo("STALE");
        assertThat(result.get("totalInput")).isEqualTo(10L);
        assertThat(result.get("totalOutput")).isNull();
        assertThat(result.get("totalCost")).isNull();
    }
}
