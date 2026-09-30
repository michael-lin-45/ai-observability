package com.observability.controller;

import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetricsQueryControllerCacheWindowTest {

    @Test
    void defaultRollingQueriesWithinOneCacheIntervalUseTheSameRange() {
        MetricsQueryService service = mock(MetricsQueryService.class);
        BackendMetricCatalog catalog = mock(BackendMetricCatalog.class);
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(
                Instant.parse("2026-08-25T10:05:12.100Z"),
                Instant.parse("2026-08-25T10:05:59.900Z"));
        when(catalog.governQuery(
                eq("RUN-005"), isNull(), any(Instant.class), any(Instant.class),
                eq("5m"), eq(Map.of())))
                .thenAnswer(invocation -> new MetricQuery(
                        "RUN-005",
                        "gen_ai.client.operation.duration",
                        invocation.getArgument(2),
                        invocation.getArgument(3),
                        "5m",
                        Map.of()));
        when(service.queryGoverned(any(MetricQuery.class)))
                .thenAnswer(invocation -> MetricQueryResult.unavailable(
                        invocation.getArgument(0), "test"));
        // This fixture reads the demo system only; the controller now always attaches the
        // server-resolved range, so the stub declares it explicitly instead of relying on a
        // "no range means every system" default.
        com.observability.security.SystemScopeService scopeService =
                mock(com.observability.security.SystemScopeService.class);
        when(scopeService.visibleSystemKeys(
                (com.observability.security.CurrentUserPrincipal) any()))
                .thenReturn(java.util.Set.of("mbank-demo"));
        MetricsQueryController controller = new MetricsQueryController(
                service, catalog, clock, Duration.ofMinutes(1), scopeService);

        controller.queryGoverned("RUN-005", null, null, null, "5m", Map.of(), null);
        controller.queryGoverned("RUN-005", null, null, null, "5m", Map.of(), null);

        ArgumentCaptor<MetricQuery> queries = ArgumentCaptor.forClass(MetricQuery.class);
        verify(service, times(2)).queryGoverned(queries.capture());
        assertThat(queries.getAllValues()).extracting(MetricQuery::to)
                .containsExactly(
                        Instant.parse("2026-08-25T10:05:00Z"),
                        Instant.parse("2026-08-25T10:05:00Z"));
        assertThat(queries.getAllValues()).extracting(MetricQuery::from)
                .containsExactly(
                        Instant.parse("2026-08-25T09:05:00Z"),
                        Instant.parse("2026-08-25T09:05:00Z"));
    }
}
