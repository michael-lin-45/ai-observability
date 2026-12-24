package com.observability.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.repository.MetricFactRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "logging.level.org.hibernate.SQL=OFF"
})
class MetricQueryAdapterContractTest {

    private static final Instant POINT_TIME = Instant.parse("2026-08-25T10:04:00Z");
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-25T10:05:00Z"), ZoneOffset.UTC);

    @Autowired
    private MetricFactRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void strictCumulativeRejectsDecreaseWithoutChangingTheNextPredecessor() {
        var adapter = strictCounters();
        var start = POINT_TIME.minusSeconds(110);
        var first = counterObservation(start, POINT_TIME.minusSeconds(90), 8).withSourceSeriesKey("a".repeat(64));
        adapter.ingest(first);
        assertThatThrownBy(() -> adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(85), 3)
                .withSourceSeriesKey("a".repeat(64)))).hasMessage("CUMULATIVE_DECREASE");
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(70), 12).withSourceSeriesKey("a".repeat(64)));
        assertThatThrownBy(() -> adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(80), 15)
                .withSourceSeriesKey("a".repeat(64)))).hasMessage("CUMULATIVE_DECREASE");
        assertThat(adapter.query(counterWindow()).points()).singleElement().extracting(MetricPoint::value).isEqualTo(12d);
    }

    @Test
    void strictCumulativeSkipsUnattributableGapAndResumesFromNewBaseline() {
        var adapter = strictCounters();
        var start = POINT_TIME.minusSeconds(900);
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(470), 20).withSourceSeriesKey("b".repeat(64)));
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(80), 90).withSourceSeriesKey("b".repeat(64)));
        assertThat(adapter.query(counterWindow()).points()).isEmpty();
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(50), 94).withSourceSeriesKey("b".repeat(64)));
        assertThat(adapter.query(counterWindow()).points()).singleElement().extracting(MetricPoint::value).isEqualTo(4d);
    }

    @Test
    void strictCumulativeAdmitsIndependentEpochsEvenWithSameSourceKey() {
        var adapter = strictCounters();
        adapter.ingest(counterObservation(POINT_TIME.minusSeconds(130), POINT_TIME.minusSeconds(110), 8)
                .withSourceSeriesKey("c".repeat(64)));
        adapter.ingest(counterObservation(POINT_TIME.minusSeconds(100), POINT_TIME.minusSeconds(90), 4)
                .withSourceSeriesKey("c".repeat(64)));
        assertThat(adapter.query(counterWindow()).points()).singleElement().extracting(MetricPoint::value).isEqualTo(12d);
    }

    @Test
    void cumulativeTimerChecksBucketsInsteadOfTheMean() {
        var adapter = strictCounters();
        var start = POINT_TIME.minusSeconds(100);
        var source = "d".repeat(64);
        adapter.ingest(histogramObservation(start, POINT_TIME.minusSeconds(70), 1, 400,
                List.of(0L, 1L, 0L)).withSourceSeriesKey(source));
        adapter.ingest(histogramObservation(start, POINT_TIME.minusSeconds(60), 2, 450,
                List.of(1L, 1L, 0L)).withSourceSeriesKey(source));
        assertThatThrownBy(() -> adapter.ingest(histogramObservation(start, POINT_TIME.minusSeconds(50),
                3, 1050, List.of(0L, 2L, 1L)).withSourceSeriesKey(source)))
                .hasMessage("CUMULATIVE_DECREASE");
        adapter.ingest(histogramObservation(start, POINT_TIME.minusSeconds(40), 3, 1050,
                List.of(1L, 1L, 1L)).withSourceSeriesKey(source));
    }

    @Test
    void strictCumulativeStillBlocksMixedLegacyAndKeyedSources() {
        var adapter = strictCounters();
        var start = POINT_TIME.minusSeconds(900);
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(80), 90).withSourceSeriesKey("b".repeat(64)));
        adapter.ingest(counterObservation(start, POINT_TIME.minusSeconds(50), 94).withSourceSeriesKey("b".repeat(64)));
        adapter.ingest(counterObservation(Instant.parse("2026-08-25T09:00:00Z"), POINT_TIME, 170.0));
        var result = adapter.query(counterWindow());
        assertThat(result.points()).isEmpty();
        assertThat(result.source()).isEqualTo("sql-source-series-cutover");
    }

    private SqlMetricQueryAdapter strictCounters() {
        var adapter = new SqlMetricQueryAdapter(repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        org.springframework.test.util.ReflectionTestUtils.setField(adapter, "fixedAdmission", true);
        return adapter;
    }

    private MetricQuery counterWindow() {
        return new MetricQuery("RUN-011", "gen_ai.client.token.usage", POINT_TIME, POINT_TIME, "5m",
                Map.of("model", "bank-model-v1")).withGrantedSystemKeys(List.of("mbank-demo"));
    }

    @Test
    void firstLongLivedCumulativeSampleWithoutBaselineIsNoDataNotAnException() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        // Worker-thread writes in the existing concurrency case commit outside
        // this test's rollback transaction. Use a dedicated identity, rather
        // than allowing that case's counter to become this case's baseline.
        String system = "contract-sparse-baseline";
        MetricObservation first = counterObservation(POINT_TIME.minusSeconds(3600), POINT_TIME, 100.0)
                .withSystemKey(system);
        assertThat(sql.ingest(first)).isEqualTo(MetricIngestResult.INSERTED);
        MetricQuery target = new MetricQuery("RUN-011", "gen_ai.client.token.usage",
                POINT_TIME, POINT_TIME, "1m",
                Map.of("gen_ai.token.type", "input", "model", "bank-model-v1"))
                .withGrantedSystemKeys(List.of(system));

        MetricQueryResult result = sql.query(target);

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void rel001SparseCumulativeBaselineDoesNotInventPeakOrLoseNextDelta() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        String name = catalog.describe("REL-016").canonicalName();
        Instant epoch = POINT_TIME.minusSeconds(3600);
        for (int i = 0; i < 2; i++) {
            Instant at = POINT_TIME.plusSeconds(i * 60);
            sql.ingest(MetricObservation.createRaw("REL-016", name, epoch, at, "raw",
                    100.0 + 30.0 * i, null, null, null, null, null, List.of(), List.of(), Map.of(),
                    MetricInstrument.COUNTER, MetricAggregationTemporality.CUMULATIVE,
                    "otlp", MetricDataStatus.FRESH, at).withSystemKey("native-jiuwen"));
        }
        RecordingRuleDerivedQuery derived = new RecordingRuleDerivedQuery(catalog, new DerivedMetricEvaluator());
        MetricQuery target = catalog.governQuery("REL-001", null, POINT_TIME,
                POINT_TIME.plusSeconds(300), "5m", Map.of())
                .withGrantedSystemKeys(List.of("native-jiuwen"));

        MetricQueryResult result = derived.evaluate(target, sql::query);

        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.timestamp()).isEqualTo(POINT_TIME.plusSeconds(300));
            assertThat(point.value()).isEqualTo(0.5);
        });
    }

    @Test
    void prometheusAndSqlExposeTheSameGovernedMetricContract() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        MetricObservation observation = MetricObservation.create(
                "RUN-005",
                "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(300),
                POINT_TIME,
                "5m",
                420.0,
                40.0,
                16_800.0,
                250.0,
                780.0,
                1_100.0,
                Map.of("model", "bank-model-v1"),
                "otlp",
                MetricDataStatus.FRESH,
                POINT_TIME).withSystemKey("mbank-demo");

        sql.ingest(observation);
        sql.ingest(observation);

        assertThat(repository.countByFingerprint(observation.fingerprint())).isEqualTo(1);

        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                series("value", 420.0),
                series("count", 40.0),
                series("sum", 16_800.0),
                series("p50", 250.0),
                series("p95", 780.0),
                series("p99", 1_100.0));
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQuery query = new MetricQuery(
                "RUN-005",
                "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(600),
                POINT_TIME.plusSeconds(60),
                "5m",
                Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        MetricQueryResult sqlResult = sql.query(query);
        MetricQueryResult prometheusResult = prometheus.query(query);

        assertEquivalent(sqlResult, prometheusResult);
        assertThat(sqlResult.source()).isEqualTo("sql");
        assertThat(prometheusResult.source()).isEqualTo("prometheus");
    }

    @Test
    void sqlMaterializesFiveMinuteIncreaseFromLongLivedCumulativeCounterAndHandlesReset() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant epoch = Instant.parse("2026-08-25T09:00:00Z");
        ingestCounter(sql, epoch, Instant.parse("2026-08-25T10:00:00Z"), 100.0);
        ingestCounter(sql, epoch, Instant.parse("2026-08-25T10:02:00Z"), 130.0);
        ingestCounter(sql, epoch, POINT_TIME, 170.0);

        MetricQuery beforeReset = new MetricQuery(
                "RUN-011", "gen_ai.client.token.usage", POINT_TIME, POINT_TIME, "5m",
                Map.of("gen_ai.token.type", "input", "model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));
        assertThat(sql.query(beforeReset).points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(70.0);

        Instant resetTime = Instant.parse("2026-08-25T10:06:00Z");
        ingestCounter(sql, resetTime, resetTime, 5.0);
        MetricQuery afterReset = new MetricQuery(
                "RUN-011", "gen_ai.client.token.usage", resetTime, resetTime, "5m",
                Map.of("gen_ai.token.type", "input", "model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));
        assertThat(sql.query(afterReset).points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(75.0);
    }

    @Test
    void sqlCombinesCumulativeHistogramBucketDeltasForFiveMinutePercentiles() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant epoch = Instant.parse("2026-08-25T09:00:00Z");
        assertThat(sql.ingest(histogramObservation(
                epoch, Instant.parse("2026-08-25T10:00:00Z"), 10, 5_000,
                List.of(0L, 5L, 10L)))).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(histogramObservation(
                epoch, Instant.parse("2026-08-25T10:02:00Z"), 14, 7_400,
                List.of(0L, 7L, 14L)))).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(histogramObservation(
                epoch, POINT_TIME, 20, 11_000,
                List.of(1L, 10L, 20L)))).isEqualTo(MetricIngestResult.INSERTED);

        MetricQuery query = new MetricQuery(
                // The first actual baseline is 10:00. End the full five-minute window at
                // 10:05, rather than claiming a complete 09:59..10:04 window from a partial delta.
                "RUN-005", "gen_ai.client.operation.duration", CLOCK.instant(), CLOCK.instant(), "5m",
                Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        MetricPoint point = sql.query(query).points().get(0);
        assertThat(point.count()).isEqualTo(10.0);
        assertThat(point.sum()).isEqualTo(6_000.0);
        assertThat(point.value()).isEqualTo(600.0);
        assertThat(point.p50()).isGreaterThan(0.0);
        assertThat(point.p95()).isGreaterThanOrEqualTo(point.p50());
    }

    @Test
    void bothAdaptersReportEmptyHistogramWindowsAsNullValueInsteadOfZero() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant epoch = Instant.parse("2026-08-25T09:00:00Z");
        // Long-lived cumulative histogram unchanged between 09:58 and 10:04:
        // OTLP resends the same cumulative value, so the 5m window delta is zero.
        assertThat(sql.ingest(histogramObservation(
                epoch, Instant.parse("2026-08-25T09:58:00Z"), 14, 7_400,
                List.of(0L, 7L, 14L)))).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(histogramObservation(
                epoch, POINT_TIME, 14, 7_400,
                List.of(0L, 7L, 14L)))).isEqualTo(MetricIngestResult.INSERTED);

        MetricQuery query = new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration", POINT_TIME, POINT_TIME, "5m",
                Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo"));

        // Recording rules keep count/sum series alive at 0 but omit the mean and
        // quantile series for an empty window, so Prometheus yields null for them.
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                series("count", 0.0),
                series("sum", 0.0));
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult sqlResult = sql.query(query);
        MetricQueryResult prometheusResult = prometheus.query(query);

        assertEquivalent(sqlResult, prometheusResult);
        assertThat(sqlResult.points()).isEmpty();
        assertThat(prometheusResult.points()).isEmpty();
    }

    @Test
    void prometheusIdleTimerCountZeroDoesNotKeepMetricFresh() {
        Instant observedAt = Instant.parse("2026-08-25T09:50:00Z");
        Instant heartbeatAt = POINT_TIME;
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                seriesSamples("value", List.of(sample(observedAt, 420.0))),
                seriesSamples("count", List.of(sample(observedAt, 40.0), sample(heartbeatAt, 0.0))),
                seriesSamples("sum", List.of(sample(observedAt, 16_800.0), sample(heartbeatAt, 0.0))));
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = prometheus.query(new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                observedAt, heartbeatAt, "5m", Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
        assertThat(result.sourceUpdatedAt()).isEqualTo(observedAt);
        assertThat(result.freshnessSeconds()).isEqualTo(900);
        assertThat(result.points()).hasSize(1);
        assertThat(result.points().get(0).timestamp()).isEqualTo(observedAt);
    }

    @Test
    void sqlTimerHeartbeatResendDoesNotKeepMetricFresh() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant epoch = Instant.parse("2026-08-25T09:00:00Z");
        assertThat(sql.ingest(histogramObservation(
                epoch, Instant.parse("2026-08-25T09:58:00Z"), 14, 7_400,
                List.of(0L, 7L, 14L)))).isEqualTo(MetricIngestResult.INSERTED);
        assertThat(sql.ingest(histogramObservation(
                epoch, POINT_TIME, 14, 7_400,
                List.of(0L, 7L, 14L)))).isEqualTo(MetricIngestResult.INSERTED);

        MetricQueryResult result = sql.query(new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME, POINT_TIME, "5m", Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.sourceUpdatedAt()).isNull();
        assertThat(result.points()).isEmpty();
    }

    @Test
    void prometheusIdleCounterZeroRemainsFresh() {
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                series("value", 0.0));
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = prometheus.query(new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(300), POINT_TIME, "5m",
                Map.of("model", "bank-model-v1")).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.sourceUpdatedAt()).isEqualTo(POINT_TIME);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
    }

    @Test
    void concurrentDuplicateIngestHasOneInsertAndNoRetryFailure() throws Exception {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        MetricObservation observation = counterObservation(
                Instant.parse("2026-08-25T09:00:00Z"), POINT_TIME, 170.0)
                // These workers commit outside the test transaction. Their legacy fact must not
                // trigger the generation cutover guard in unrelated keyed-series fixtures.
                .withSystemKey("mbank-concurrent");
        int workers = 4;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(workers);
        try {
            var futures = java.util.stream.IntStream.range(0, workers)
                    .mapToObj(ignored -> executor.submit(() -> {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        return sql.ingest(observation);
                    }))
                    .toList();
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            Set<MetricIngestResult> results = futures.stream().map(future -> {
                try {
                    return future.get(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }).collect(Collectors.toSet());
            assertThat(results).containsExactlyInAnyOrder(
                    MetricIngestResult.INSERTED, MetricIngestResult.DUPLICATE);
            assertThat(repository.countByFingerprint(observation.fingerprint())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            // Worker threads committed this single row outside @DataJpaTest's rollback transaction;
            // delete ONLY this test's committed fingerprint in a new transaction so shared-context tests stay clean.
            TransactionTemplate cleanupTx = new TransactionTemplate(transactionManager);
            cleanupTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            cleanupTx.executeWithoutResult(status ->
                    jdbc.update("DELETE FROM metric_fact WHERE fingerprint = ?", observation.fingerprint()));
        }
        assertThat(repository.countByFingerprint(observation.fingerprint())).isZero();
    }

    @Test
    void unavailablePrometheusIsRepresentedExplicitly() {
        PrometheusRangeClient client = (promql, from, to, step) -> {
            throw new MetricSourceUnavailableException("prometheus unavailable");
        };
        PrometheusMetricQueryAdapter adapter = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = adapter.query(new MetricQuery(
                "RUN-005",
                "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(600),
                POINT_TIME,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.metricId()).isEqualTo("RUN-005");
        assertThat(result.status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(result.points()).isEmpty();
        assertThat(result.source()).isEqualTo("prometheus");
    }

    @Test
    void availableMetricWithoutSamplesIsNoDataInBothAdapters() {
        MetricQuery query = new MetricQuery(
                "RUN-002",
                "ai.agent.turn.duration",
                POINT_TIME.minusSeconds(300),
                POINT_TIME,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo"));
        PrometheusMetricQueryAdapter prometheus = new PrometheusMetricQueryAdapter(
                (promql, from, to, step) -> List.of(), CLOCK, Duration.ofMinutes(10));
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));

        assertThat(prometheus.query(query).status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(sql.query(query).status()).isEqualTo(MetricDataStatus.NO_DATA);
    }

    @Test
    void sqlDerivesQlt011FromRawRagHitSamples() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant first = Instant.parse("2026-08-25T10:02:00Z");
        Instant second = Instant.parse("2026-08-25T10:04:00Z");
        sql.ingest(ragHitObservation(first, 2, 2));
        sql.ingest(ragHitObservation(second, 2, 0));

        MetricQueryResult result = sql.query(new MetricQuery(
                "QLT-011", "ai.agent.rag.retrieval.empty.result.rate",
                POINT_TIME,
                POINT_TIME, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("sql-rag-derived");
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(0.5);
            assertThat(point.count()).isEqualTo(4.0);
            assertThat(point.sum()).isEqualTo(2.0);
        });
    }

    @Test
    void sqlDerivesQlt011AsARealZeroWhenEveryRagQueryHits() {
        SqlMetricQueryAdapter sql = new SqlMetricQueryAdapter(
                repository, new ObjectMapper(), CLOCK, Duration.ofMinutes(10));
        Instant observed = Instant.parse("2026-08-25T10:04:00Z");
        sql.ingest(ragHitObservation(observed, 2, 2));

        MetricQueryResult result = sql.query(new MetricQuery(
                "QLT-011", "ai.agent.rag.retrieval.empty.result.rate",
                POINT_TIME,
                POINT_TIME, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().satisfies(point -> {
            assertThat(point.value()).isEqualTo(0.0);
            assertThat(point.hasObservation()).isTrue();
        });
    }

    @Test
    void invalidCatalogIdentityIsRejectedInsteadOfReportedAsSourceOutage() {
        PrometheusMetricQueryAdapter adapter = new PrometheusMetricQueryAdapter(
                (promql, from, to, step) -> List.of(), CLOCK, Duration.ofMinutes(10));

        assertThatThrownBy(() -> adapter.query(new MetricQuery(
                "bad{selector}",
                "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(600),
                POINT_TIME,
                "5m",
                Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid metric ID");
    }

    @Test
    void prometheusKeepsSeriesWithDifferentBusinessDimensionsSeparate() {
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                series("value", 420.0, "model-a"),
                series("p95", 780.0, "model-a"),
                series("value", 840.0, "model-b"),
                series("p95", 1_560.0, "model-b"));
        PrometheusMetricQueryAdapter adapter = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = adapter.query(new MetricQuery(
                "RUN-005", "gen_ai.client.operation.duration",
                POINT_TIME.minusSeconds(300), POINT_TIME, "5m", Map.of()).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.points()).hasSize(2);
        assertThat(result.points()).extracting(point -> point.tags().get("model"))
                .containsExactlyInAnyOrder("model-a", "model-b");
        assertThat(result.points()).extracting(MetricPoint::value)
                .containsExactlyInAnyOrder(420.0, 840.0);
    }

    @Test
    void prometheusRestoresCatalogTagNamesAndDropsTelemetryInfrastructureLabels() {
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                new PrometheusRangeClient.PrometheusSeries(
                        Map.of(
                                "metric_id", "RUN-011",
                                "window", "5m",
                                "statistic", "value",
                                "gen_ai_token_type", "input",
                                "model", "bank-model-v1",
                                "service_name", "agent-instance-a",
                                "otel_scope_name", "io.micrometer",
                                "system_key", "mbank-demo"),
                        List.of(new PrometheusRangeClient.PrometheusSample(POINT_TIME, 123.0))));
        PrometheusMetricQueryAdapter adapter = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = adapter.query(new MetricQuery(
                "RUN-011", "gen_ai.client.token.usage",
                POINT_TIME.minusSeconds(300), POINT_TIME, "5m",
                Map.of("gen_ai.token.type", "input")).withGrantedSystemKeys(java.util.List.of("mbank-demo")));

        assertThat(result.points()).singleElement().satisfies(point ->
                assertThat(point.tags()).containsExactlyInAnyOrderEntriesOf(Map.of(
                        "gen_ai.token.type", "input",
                        "model", "bank-model-v1")));
    }

    @Test
    void prometheusRestoresGenAiRequestModelToCatalogModelTag() {
        PrometheusRangeClient client = (promql, from, to, step) -> List.of(
                new PrometheusRangeClient.PrometheusSeries(
                        Map.of(
                                "metric_id", "RUN-011",
                                "window", "5m",
                                "statistic", "value",
                                "gen_ai_token_type", "input",
                                "gen_ai_request_model", "sensenova-6.8-flash-lite",
                                "system_key", "mobile-bank-jiuwen-java"),
                        List.of(new PrometheusRangeClient.PrometheusSample(POINT_TIME, 321.0))));
        PrometheusMetricQueryAdapter adapter = new PrometheusMetricQueryAdapter(
                client, CLOCK, Duration.ofMinutes(10));

        MetricQueryResult result = adapter.query(new MetricQuery(
                "RUN-011", "gen_ai.client.token.usage",
                POINT_TIME.minusSeconds(300), POINT_TIME, "5m",
                Map.of("gen_ai.token.type", "input")).withGrantedSystemKeys(java.util.List.of("mobile-bank-jiuwen-java")));

        assertThat(result.points()).singleElement().satisfies(point ->
                assertThat(point.tags()).containsExactlyInAnyOrderEntriesOf(Map.of(
                        "gen_ai.token.type", "input",
                        "model", "sensenova-6.8-flash-lite")));
    }

    private static PrometheusRangeClient.PrometheusSample sample(Instant timestamp, double value) {
        return new PrometheusRangeClient.PrometheusSample(timestamp, value);
    }

    private static PrometheusRangeClient.PrometheusSeries seriesSamples(
            String statistic, List<PrometheusRangeClient.PrometheusSample> samples) {
        java.util.LinkedHashMap<String, String> labels = new java.util.LinkedHashMap<>();
        labels.put("metric_id", "RUN-005");
        labels.put("window", "5m");
        labels.put("statistic", statistic);
        labels.put("model", "bank-model-v1");
        // 真实抓取会带 ingest 写入的 system_key；缺它就该被授权范围挡掉，不能当"无归属可读"。
        labels.put("system_key", "mbank-demo");
        return new PrometheusRangeClient.PrometheusSeries(Map.copyOf(labels), samples);
    }

    private static PrometheusRangeClient.PrometheusSeries series(String statistic, double value) {
        return series(statistic, value, null);
    }

    private static PrometheusRangeClient.PrometheusSeries series(
            String statistic, double value, String model) {
        java.util.LinkedHashMap<String, String> labels = new java.util.LinkedHashMap<>();
        labels.put("metric_id", "RUN-005");
        labels.put("window", "5m");
        labels.put("statistic", statistic);
        labels.put("model", model == null ? "bank-model-v1" : model);
        labels.put("system_key", "mbank-demo");
        return new PrometheusRangeClient.PrometheusSeries(
                Map.copyOf(labels),
                List.of(new PrometheusRangeClient.PrometheusSample(POINT_TIME, value)));
    }

    private void ingestCounter(SqlMetricQueryAdapter sql, Instant epoch, Instant time, double value) {
        assertThat(sql.ingest(counterObservation(epoch, time, value)))
                .isEqualTo(MetricIngestResult.INSERTED);
    }

    private MetricObservation counterObservation(Instant epoch, Instant time, double value) {
        return MetricObservation.createRaw(
                "RUN-011", "gen_ai.client.token.usage", epoch, time, "raw",
                value, null, null, null, null, null,
                List.of(), List.of(),
                Map.of("gen_ai.token.type", "input", "model", "bank-model-v1"),
                MetricInstrument.COUNTER, MetricAggregationTemporality.CUMULATIVE,
                "otlp", MetricDataStatus.FRESH, time).withSystemKey("mbank-demo");
    }

    private MetricObservation histogramObservation(
            Instant epoch, Instant time, double count, double sum, List<Long> buckets) {
        return MetricObservation.createRaw(
                "RUN-005", "gen_ai.client.operation.duration", epoch, time, "raw",
                sum / count, count, sum, null, null, null,
                buckets, List.of(100.0, 500.0),
                Map.of("model", "bank-model-v1"),
                MetricInstrument.TIMER, MetricAggregationTemporality.CUMULATIVE,
                "otlp", MetricDataStatus.FRESH, time).withSystemKey("mbank-demo");
    }

    private MetricObservation ragHitObservation(Instant time, double count, double sum) {
        return MetricObservation.createRaw(
                RagHitRateProjection.RAW_METRIC_ID, RagHitRateProjection.RAW_CANONICAL_NAME,
                time.minusSeconds(60), time, "raw", sum / count, count, sum,
                null, null, null, List.of(), List.of(),
                Map.of("collection", "demo-product-catalog-v1"),
                MetricInstrument.DISTRIBUTION_SUMMARY, MetricAggregationTemporality.DELTA,
                "otlp", MetricDataStatus.FRESH, time).withSystemKey("mbank-demo");
    }

    private static void assertEquivalent(MetricQueryResult sql, MetricQueryResult prometheus) {
        assertThat(prometheus.metricId()).isEqualTo(sql.metricId());
        assertThat(prometheus.window()).isEqualTo(sql.window());
        assertThat(prometheus.status()).isEqualTo(sql.status());
        assertThat(prometheus.sourceUpdatedAt()).isEqualTo(sql.sourceUpdatedAt());
        assertThat(prometheus.freshnessSeconds()).isEqualTo(sql.freshnessSeconds());
        assertThat(prometheus.points()).hasSameSizeAs(sql.points());
        if (sql.points().isEmpty()) {
            return;
        }

        MetricPoint expected = sql.points().get(0);
        MetricPoint actual = prometheus.points().get(0);
        assertThat(actual.timestamp()).isEqualTo(expected.timestamp());
        assertThat(actual.value()).isEqualTo(expected.value());
        assertThat(actual.count()).isEqualTo(expected.count());
        assertThat(actual.sum()).isEqualTo(expected.sum());
        assertThat(actual.p50()).isEqualTo(expected.p50());
        assertThat(actual.p95()).isEqualTo(expected.p95());
        assertThat(actual.p99()).isEqualTo(expected.p99());
        assertThat(actual.tags()).isEqualTo(expected.tags());
    }
}
