package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.service.MetricsQueryService;
import com.observability.service.SettingsService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MetricsBatchQueryControllerTest {

    private static final Instant TO = Instant.parse("2026-08-30T12:00:00Z");
    private final MetricsQueryService service = mock(MetricsQueryService.class);

    /**
     * Batch reads are scoped server-side now, so this fixture declares the range its account may
     * see instead of relying on a "no range means every system" default.
     */
    private final com.observability.security.SystemScopeService scopeService =
            mock(com.observability.security.SystemScopeService.class);

    {
        when(scopeService.visibleSystemKeys(
                (com.observability.security.CurrentUserPrincipal) org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.Set.of("mbank-demo"));
    }

    private final MetricsQueryController controller = new MetricsQueryController(
            service,
            new BackendMetricCatalog(),
            Clock.fixed(TO, ZoneOffset.UTC),
            Duration.ofMinutes(1),
            scopeService);

    @Test
    void batchDeduplicatesIdsAndPreservesPerItemStates() {
        when(service.queryGovernedBatch(anyMap())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            LinkedHashMap<String, MetricQueryResult> results = new LinkedHashMap<>();
            results.put("RUN-002", MetricQueryResult.noData(queries.get("RUN-002"), "prometheus"));
            results.put("GOV-004", MetricQueryResult.waitingEvaluation(
                    queries.get("GOV-004"), "catalog"));
            return Map.copyOf(results);
        });

        ApiResponse<Map<String, MetricQueryResult>> response = controller.queryBatch(
                new MetricBatchQueryRequest(
                        List.of("RUN-002", "GOV-004", "RUN-002"),
                        TO.minusSeconds(3_600), TO, "5m"), null);

        assertThat(response.getCode()).isZero();
        assertThat(response.getData()).containsOnlyKeys("RUN-002", "GOV-004");
        assertThat(response.getData().get("RUN-002").status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(response.getData().get("GOV-004").status())
                .isEqualTo(MetricDataStatus.WAITING_EVALUATION);
    }

    @Test
    void batchAcceptsAFullCatalogOfIds() {
        List<String> ids = new BackendMetricCatalog().listCatalog().stream()
                .map(com.observability.metrics.BackendMetricCatalog.MetricCatalogEntry::metricId)
                .toList();
        when(service.queryGovernedBatch(anyMap())).thenReturn(Map.of());

        ApiResponse<Map<String, MetricQueryResult>> response = controller.queryBatch(
                new MetricBatchQueryRequest(ids, TO.minusSeconds(300), TO, "5m"), null);

        assertThat(ids).hasSize(99).contains("AGT-020");
        assertThat(response.getCode()).isZero();
        verify(service).queryGovernedBatch(anyMap());
    }

    @Test
    void batchRejectsMoreThanCatalogUniqueIdsBeforeAnyQuery() {
        int limit = new BackendMetricCatalog().listCatalog().size();
        List<String> ids = IntStream.rangeClosed(1, limit + 1)
                .mapToObj(index -> "INVALID-" + index)
                .toList();

        ApiResponse<Map<String, MetricQueryResult>> response = controller.queryBatch(
                new MetricBatchQueryRequest(ids, TO.minusSeconds(300), TO, "5m"), null);

        assertThat(response.getCode()).isEqualTo(400);
        assertThat(response.getData()).isNull();
        verify(service, never()).queryGovernedBatch(anyMap());
    }

    @Test
    void batchRejectsUnsupportedRangeAndStep() {
        ApiResponse<Map<String, MetricQueryResult>> tooWide = controller.queryBatch(
                new MetricBatchQueryRequest(
                        List.of("RUN-002"), TO.minus(Duration.ofDays(91)), TO, "5m"), null);
        ApiResponse<Map<String, MetricQueryResult>> badStep = controller.queryBatch(
                new MetricBatchQueryRequest(
                        List.of("RUN-002"), TO.minusSeconds(300), TO, "1m"), null);

        assertThat(tooWide.getCode()).isEqualTo(400);
        assertThat(badStep.getCode()).isEqualTo(400);
        verify(service, never()).queryGovernedBatch(anyMap());
    }

    @Test
    void defaultDisablesTheDemoFlagInAuthAndRefusesTheMarkedRoute() {
        SettingsService settings = new SettingsService(new MockEnvironment());
        assertThat(settings.getFeatureFlags()).containsEntry("demoMetricWindow7d", false);

        assertThat(controller.queryBatch(weeklyRequest("DEMO_7D", Duration.ofDays(7), "5m"), null).getCode())
                .isEqualTo(400);
        verify(service, never()).queryGovernedDemo7dBatch(anyMap());
    }

    @Test
    void deployedFlagAcceptsOnlyMarkedWeeklyRequestsWithinSevenDaysAtFiveMinuteResolution() {
        var principal = mock(com.observability.security.CurrentUserPrincipal.class);
        when(scopeService.requireReadableSystems(null, principal)).thenReturn(List.of("mbank-demo"));
        SettingsService settings = new SettingsService(new MockEnvironment()
                .withProperty("observability.metrics.demo-window-7d.enabled", "true"));
        assertThat(settings.getFeatureFlags()).containsEntry("demoMetricWindow7d", true);
        MetricsQueryController optedIn = new MetricsQueryController(
                service, new BackendMetricCatalog(), Clock.fixed(TO, ZoneOffset.UTC),
                Duration.ofMinutes(1), scopeService, settings.isDemoMetricWindow7dEnabled());
        when(service.queryGovernedDemo7dBatch(anyMap())).thenAnswer(invocation -> {
            Map<String, MetricQuery> queries = invocation.getArgument(0);
            assertThat(queries.values()).singleElement().satisfies(query -> {
                assertThat(query.from()).isEqualTo(TO.minus(Duration.ofDays(7)));
                assertThat(query.to()).isEqualTo(TO);
                assertThat(query.window()).isEqualTo("5m");
                assertThat(query.readableSystemKeys()).containsExactly("mbank-demo");
            });
            return Map.of();
        });

        when(service.queryGovernedBatch(anyMap())).thenReturn(Map.of());
        assertThat(optedIn.queryBatch(weeklyRequest(null, Duration.ofDays(7), "5m"), principal).getCode())
                .isZero();
        assertThat(optedIn.queryBatch(weeklyRequest(null, Duration.ofDays(30), "5m"), principal).getCode())
                .isZero();
        assertThat(optedIn.queryBatch(weeklyRequest(null, Duration.ofDays(90), "5m"), principal).getCode())
                .isZero();
        assertThat(optedIn.queryBatch(weeklyRequest(null, Duration.ofDays(91), "5m"), principal).getCode())
                .isEqualTo(400);
        assertThat(optedIn.queryBatch(weeklyRequest("DEMO_7D", Duration.ofDays(7).plusNanos(1), "5m"), principal).getCode())
                .isEqualTo(400);
        assertThat(optedIn.queryBatch(weeklyRequest("DEMO_7D", Duration.ofDays(7), "1h"), principal).getCode())
                .isEqualTo(400);
        assertThat(optedIn.queryBatch(weeklyRequest("UNKNOWN", Duration.ofDays(7), "5m"), principal).getCode())
                .isEqualTo(400);
        assertThat(optedIn.queryBatch(weeklyRequest("DEMO_7D", Duration.ofDays(7), "5m"), principal).getCode())
                .isZero();
        verify(service).queryGovernedDemo7dBatch(anyMap());

        when(service.queryGovernedBatch(anyMap())).thenReturn(Map.of());
        assertThat(optedIn.queryBatch(weeklyRequest(null, Duration.ofHours(24), "5m"), principal).getCode()).isZero();
        verify(service, org.mockito.Mockito.times(4)).queryGovernedBatch(anyMap());
    }

    private static MetricBatchQueryRequest weeklyRequest(String displayWindow, Duration duration, String step) {
        return new MetricBatchQueryRequest(List.of("RUN-011"), TO.minus(duration), TO, step, null, displayWindow);
    }
}
