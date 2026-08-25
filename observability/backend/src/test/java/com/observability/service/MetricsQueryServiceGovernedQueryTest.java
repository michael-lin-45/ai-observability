package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.metrics.CachedMetricQueryService;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryPort;
import com.observability.metrics.MetricQueryResult;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetricsQueryServiceGovernedQueryTest {

    @Test
    void prometheusOutageFallsBackToAuthoritativeSqlWithVisibleSource() {
        MetricQuery query = query();
        MetricQueryPort prometheus = ignored -> MetricQueryResult.unavailable(query, "prometheus");
        MetricQueryPort sql = ignored -> fresh(query, "sql");
        MetricsQueryService service = service();
        service.configureGovernedMetricPorts(prometheus, sql, "prometheus");

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql-fallback");
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(420.0);
    }

    @Test
    void prometheusEmptyRangeFallsBackToAuthoritativeSqlWithVisibleSource() {
        MetricQuery query = query();
        MetricQueryPort prometheus = ignored -> new MetricQueryResult(
                ignored.metricId(), ignored.canonicalName(), ignored.window(),
                List.of(), MetricDataStatus.WAITING_SOURCE, null, 0, "prometheus");
        MetricQueryPort sql = ignored -> fresh(query, "sql");
        MetricsQueryService service = service();
        service.configureGovernedMetricPorts(prometheus, sql, "prometheus");

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql-fallback");
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(420.0);
    }

    @Test
    void sqlModeNeverCallsPrometheus() {
        AtomicBoolean prometheusCalled = new AtomicBoolean(false);
        MetricQueryPort prometheus = ignored -> {
            prometheusCalled.set(true);
            return MetricQueryResult.unavailable(ignored, "prometheus");
        };
        MetricsQueryService service = service();
        service.configureGovernedMetricPorts(prometheus, ignored -> fresh(ignored, "sql"), "sql");

        MetricQueryResult result = service.queryGoverned(query());

        assertThat(prometheusCalled).isFalse();
        assertThat(result.source()).isEqualTo("sql");
    }

    @Test
    void governedQueryUsesCacheBeforeCallingMetricPorts() {
        MetricQuery query = query();
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        when(cache.query(eq(query), any())).thenReturn(fresh(query, "redis-cache"));
        AtomicBoolean prometheusCalled = new AtomicBoolean(false);
        MetricQueryPort prometheus = ignored -> {
            prometheusCalled.set(true);
            return fresh(ignored, "prometheus");
        };
        MetricsQueryService service = service();
        service.configureGovernedMetricPorts(prometheus, ignored -> fresh(ignored, "sql"), "prometheus");
        service.configureGovernedMetricCache(cache);

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.source()).isEqualTo("redis-cache");
        assertThat(prometheusCalled).isFalse();
        verify(cache).query(eq(query), any());
    }

    private MetricsQueryService service() {
        return new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                mock(SpanRepository.class),
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class));
    }

    private MetricQuery query() {
        return new MetricQuery(
                "RUN-005",
                "gen_ai.client.operation.duration",
                Instant.parse("2026-08-25T09:59:00Z"),
                Instant.parse("2026-08-25T10:04:00Z"),
                "5m",
                Map.of());
    }

    private MetricQueryResult fresh(MetricQuery query, String source) {
        Instant time = Instant.parse("2026-08-25T10:04:00Z");
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(time, 420.0, 40.0, 16_800.0,
                        250.0, 780.0, 1_100.0, Map.of())),
                MetricDataStatus.FRESH, time, 0, source);
    }
}
