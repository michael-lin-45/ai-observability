package com.observability.metrics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.AccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The hot layer must be narrowed the same way the authoritative SQL layer is: the authorized range
 * becomes a PromQL selector, an unresolved range is refused before any call, and a returned series is
 * only usable when it can be attributed to a granted system (ruling R-41, invariant I-14).
 */
class PrometheusMetricQueryAdapterSystemScopeTest {

    private static final Instant POINT_TIME = Instant.parse("2026-09-30T10:04:00Z");
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-09-30T10:05:00Z"), ZoneOffset.UTC);
    private static final String GRANTED_A = "mbank-demo";
    private static final String GRANTED_B = "openjiuwen-core";
    private static final String UNGRANTED = "ghost-tenant";

    private final List<String> issuedPromql = new ArrayList<>();

    @Test
    void aMultiSystemGrantBecomesAnExplicitSystemKeySelector() {
        MetricQueryResult result = adapterReturning(series(GRANTED_A, 100.0), series(GRANTED_B, 200.0))
                .query(query(List.of(GRANTED_A, GRANTED_B), null));

        assertThat(issuedPromql).hasSize(1);
        assertThat(issuedPromql.get(0)).contains("system_key=~\"mbank-demo|openjiuwen-core\"");
        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(MetricPoint::systemKey)
                .containsExactlyInAnyOrder(GRANTED_A, GRANTED_B);
    }

    @Test
    void aSingleSystemGrantKeepsTheExactMatcher() {
        adapterReturning(series(GRANTED_A, 100.0))
                .query(query(List.of(GRANTED_A, GRANTED_B), GRANTED_A));

        assertThat(issuedPromql).hasSize(1);
        assertThat(issuedPromql.get(0)).contains("system_key=\"mbank-demo\"");
    }

    @Test
    void theSystemKeyLabelIsReportedPerPointInsteadOfBeingMixedIntoBusinessTags() {
        MetricQueryResult result = adapterReturning(series(GRANTED_B, 200.0))
                .query(query(List.of(GRANTED_B), null));

        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.systemKey()).isEqualTo(GRANTED_B);
            assertThat(point.tags()).containsExactlyInAnyOrderEntriesOf(Map.of("model", "bank-model-v1"));
        });
    }

    @Test
    void aSeriesTheSourceReturnedOutsideTheGrantIsDroppedRatherThanMerged() {
        MetricQueryResult result = adapterReturning(
                series(GRANTED_A, 100.0), series(UNGRANTED, 900.0))
                .query(query(List.of(GRANTED_A), null));

        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.systemKey()).isEqualTo(GRANTED_A);
            assertThat(point.value()).isEqualTo(100.0);
        });
    }

    @Test
    void aSeriesWithoutAnySystemAttributionIsNotEvidence() {
        MetricQueryResult result = adapterReturning(new PrometheusRangeClient.PrometheusSeries(
                Map.of("metric_id", "RUN-005", "window", "5m", "statistic", "value",
                        "model", "bank-model-v1"),
                List.of(new PrometheusRangeClient.PrometheusSample(POINT_TIME, 420.0))))
                .query(query(List.of(GRANTED_A), null));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"AGT-002, ai.agent.run.success.rate", "REL-005, ai.agent.http.request.error.rate"})
    void denominatorAloneDoesNotPublishOrRefreshATerminalRatio(String metricId, String canonicalName) {
        Instant observedAt = POINT_TIME.minusSeconds(900);
        var count = ratioSeries(metricId, "count", POINT_TIME, 19.224);
        var adapter = adapterReturning(count, ratioSeries(metricId, "value", observedAt, 0.0));
        var query = new MetricQuery(metricId, canonicalName, observedAt, POINT_TIME, "5m", Map.of())
                .withGrantedSystemKeys(List.of(GRANTED_A));

        var missing = adapterReturning(count).query(query);
        assertThat(missing.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(missing.points()).isEmpty();
        assertThat(missing.sourceUpdatedAt()).isNull();

        var observed = adapter.query(query);
        assertThat(observed.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(observed.sourceUpdatedAt()).isEqualTo(observedAt);
        assertThat(observed.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
    }

    @Test
    void anEmptyGrantReadsNothingAndNeverCallsTheSource() {
        MetricQueryResult result = adapterReturning(series(GRANTED_A, 100.0))
                .query(query(List.of(), null));

        assertThat(result.points()).isEmpty();
        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.source()).isEqualTo("prometheus-scope-denied");
        assertThat(issuedPromql).isEmpty();
    }

    @Test
    void aQueryCarryingNoResolvedGrantIsRefusedBeforeReachingPrometheus() {
        PrometheusMetricQueryAdapter adapter = adapterReturning(series(GRANTED_A, 100.0));
        MetricQuery unscoped = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME, POINT_TIME, "5m", Map.of());

        assertThatThrownBy(() -> adapter.query(unscoped))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("system scope");
        assertThatThrownBy(() -> adapter.query(
                unscoped.withGrantedSystemKeys(List.of(GRANTED_A)).withSystemKey(UNGRANTED)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("SYSTEM_SCOPE_FORBIDDEN");
        assertThat(issuedPromql).isEmpty();
    }

    @Test
    void dottedAndUnderscoredSystemGrantsAreLiteralAndCannotMatchAForeignSystem() {
        var result = adapterReturning(series("inventory.api", 11), series("orders_api", 12), series("inventoryXapi", 99))
                .query(query(List.of("orders_api", "inventory.api"), null));
        assertThat(issuedPromql).hasSize(1);
        assertThat(issuedPromql.get(0)).contains("system_key=~\"inventory\\\\.api|orders_api\"");
        assertThat(result.points()).extracting(MetricPoint::systemKey).containsExactlyInAnyOrder("inventory.api", "orders_api");
        assertThat(result.points()).extracting(MetricPoint::value).doesNotContain(99d);
    }

    private PrometheusMetricQueryAdapter adapterReturning(
            PrometheusRangeClient.PrometheusSeries... series) {
        PrometheusRangeClient client = (promql, from, to, step) -> {
            issuedPromql.add(promql);
            return List.of(series);
        };
        return new PrometheusMetricQueryAdapter(client, CLOCK, Duration.ofMinutes(10));
    }

    private MetricQuery query(List<String> granted, String systemKey) {
        MetricQuery query = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME, POINT_TIME, "5m", Map.of());
        if (systemKey != null) {
            query = query.withSystemKey(systemKey);
        }
        return query.withGrantedSystemKeys(granted);
    }

    private static PrometheusRangeClient.PrometheusSeries series(String systemKey, double value) {
        return new PrometheusRangeClient.PrometheusSeries(
                Map.of("metric_id", "RUN-005", "window", "5m", "statistic", "value",
                        "system_key", systemKey, "model", "bank-model-v1"),
                List.of(new PrometheusRangeClient.PrometheusSample(POINT_TIME, value)));
    }

    private static PrometheusRangeClient.PrometheusSeries ratioSeries(
            String metricId, String statistic, Instant timestamp, double value) {
        return new PrometheusRangeClient.PrometheusSeries(
                Map.of("metric_id", metricId, "window", "5m", "statistic", statistic, "system_key", GRANTED_A),
                List.of(new PrometheusRangeClient.PrometheusSample(timestamp, value)));
    }
}
