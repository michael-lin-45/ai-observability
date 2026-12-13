package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.model.MetricDailyRollup;
import com.observability.repository.MetricDailyRollupRepository;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricDailyRollupTest {

    // Current time: 2026-12-11T12:00:00Z (T0 = 2026-12-11, T-1 = 2026-12-10, T-2 = 2026-12-09)
    private static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String SYSTEM_A = "mbank-demo";
    private static final String SYSTEM_B = "mobile-bank-jiuwen-java";

    @Autowired
    private MetricFactRepository factRepository;

    @Autowired
    private MetricDailyRollupRepository rollupRepository;

    private SqlMetricQueryAdapter adapter;
    private MetricDailyRollupService rollupService;
    private BackendMetricCatalog catalog;

    @BeforeEach
    void setUp() {
        catalog = new BackendMetricCatalog();
        adapter = new SqlMetricQueryAdapter(factRepository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10), catalog);
        adapter.setDailyRollupRepository(rollupRepository);
        rollupService = new MetricDailyRollupService(factRepository, rollupRepository, adapter, CLOCK, true, 7);
    }

    @Test
    void rollsUpClosedDaysIdempotentlyAndServesHybridOneDayQueryWithScopeIsolation() {
        String run011Name = catalog.describe("RUN-011").canonicalName();
        // Seed T-2 (Dec 9), T-1 (Dec 10), and open T0 (Dec 11) DELTA counters for RUN-011
        ingestCounter(SYSTEM_A, "RUN-011", run011Name, Instant.parse("2026-12-09T03:00:00Z"), 100.0);
        ingestCounter(SYSTEM_A, "RUN-011", run011Name, Instant.parse("2026-12-09T15:00:00Z"), 250.0);
        ingestCounter(SYSTEM_A, "RUN-011", run011Name, Instant.parse("2026-12-10T08:00:00Z"), 400.0);
        ingestCounter(SYSTEM_A, "RUN-011", run011Name, Instant.parse("2026-12-11T06:00:00Z"), 75.0);
        // Seed another system on T-1 to verify strict scope isolation
        ingestCounter(SYSTEM_B, "RUN-011", run011Name, Instant.parse("2026-12-10T09:00:00Z"), 999.0);

        // Before rollup: 1d query falls back seamlessly to live metric_fact
        MetricQuery queryA = catalog.governQuery(
                        "RUN-011", null,
                        Instant.parse("2026-12-09T00:00:00Z"),
                        Instant.parse("2026-12-12T00:00:00Z"),
                        "1d", Map.of())
                .withGrantedSystemKeys(List.of(SYSTEM_A));
        MetricQueryResult liveResult = adapter.query(queryA);
        assertThat(liveResult.source()).isEqualTo("sql");
        assertThat(liveResult.points()).extracting(MetricPoint::value).containsExactly(350.0, 400.0, 75.0);

        // Open current day (Dec 11) must be refused by rollupDay
        assertThat(rollupService.rollupDay(LocalDate.of(2026, 12, 11))).isZero();

        // Roll up closed days (Dec 9 & Dec 10)
        int firstRun = rollupService.rollupRecentClosedDays(7);
        assertThat(firstRun).isEqualTo(3); // SYSTEM_A Dec 9, SYSTEM_A Dec 10, SYSTEM_B Dec 10
        assertThat(rollupRepository.count()).isEqualTo(3);

        // Idempotent re-run must not duplicate rows
        int secondRun = rollupService.rollupRecentClosedDays(7);
        assertThat(secondRun).isEqualTo(3);
        assertThat(rollupRepository.count()).isEqualTo(3);

        // Hybrid read: T-2 & T-1 from metric_daily_rollup + live T0 from metric_fact, strictly scoped to SYSTEM_A
        MetricQueryResult hybridResult = adapter.query(queryA);
        assertThat(hybridResult.source()).isEqualTo("sql-daily-rollup");
        assertThat(hybridResult.points()).hasSize(3);
        assertThat(hybridResult.points()).extracting(MetricPoint::systemKey).containsOnly(SYSTEM_A);
        assertThat(hybridResult.points()).extracting(MetricPoint::value).containsExactly(350.0, 400.0, 75.0);
    }

    @Test
    void mergesHistogramBucketsExactlyForTimerPercentiles() {
        List<Double> bounds = List.of(100.0, 500.0, 1000.0);
        // Morning: 10 fast calls in [0, 100] ms
        ingestTimer(SYSTEM_A, Instant.parse("2026-12-10T02:00:00Z"), 10.0, 500.0, bounds, List.of(10L, 0L, 0L, 0L));
        // Afternoon: 10 slower calls in (500, 1000] ms
        ingestTimer(SYSTEM_A, Instant.parse("2026-12-10T14:00:00Z"), 10.0, 7500.0, bounds, List.of(0L, 0L, 10L, 0L));

        int upserted = rollupService.rollupDay(LocalDate.of(2026, 12, 10));
        assertThat(upserted).isEqualTo(1);

        MetricDailyRollup row = rollupRepository.findAll().get(0);
        assertThat(row.getSampleCount()).isEqualTo(20.0);
        assertThat(row.getSampleSum()).isEqualTo(8000.0);
        assertThat(row.getValue()).isEqualTo(400.0);
        assertThat(row.getBucketCountsJson()).isEqualTo("[10,0,10,0]");
        // Exact P95 from merged [10, 0, 10, 0] over bounds [100, 500, 1000]:
        // rank = 0.95 * 20 = 19 -> 9th element of 10 in (500, 1000] => 500 + 0.9 * 500 = 950.0
        assertThat(row.getP95()).isEqualTo(950.0);
    }

    private void ingestCounter(String systemKey, String metricId, String canonicalName, Instant end, double value) {
        adapter.ingest(MetricObservation.createRaw(
                metricId, canonicalName, end.minus(Duration.ofMinutes(5)), end, "5m",
                value, null, null, null, null, null, List.of(), List.of(),
                Map.of("gen_ai.token.type", "input"), MetricInstrument.COUNTER, MetricAggregationTemporality.DELTA,
                "otlp-test", MetricDataStatus.FRESH, end).withSystemKey(systemKey));
    }

    private void ingestTimer(String systemKey, Instant end, double count, double sum,
                             List<Double> bounds, List<Long> buckets) {
        adapter.ingest(MetricObservation.createRaw(
                "RUN-005", "llm.operation.duration", end.minus(Duration.ofMinutes(5)), end, "5m",
                sum / count, count, sum, null, null, null, buckets, bounds,
                Map.of(), MetricInstrument.TIMER, MetricAggregationTemporality.DELTA,
                "otlp-test", MetricDataStatus.FRESH, end).withSystemKey(systemKey));
    }
}
