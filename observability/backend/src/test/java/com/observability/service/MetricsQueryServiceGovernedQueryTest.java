package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.observability.metrics.CachedMetricQueryService;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.DerivedMetricEvaluator;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryPort;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.metrics.SdkRootCohortQuery;
import com.observability.metrics.NativeRunCohortQuery;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MetricsQueryServiceGovernedQueryTest {

    @Test
    void demoWeekPhysicalReadsUseTheNormalPrometheusFallbackWithoutCacheWrites() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        MetricQueryPort hot = mock(MetricQueryPort.class);
        MetricQueryPort sql = mock(MetricQueryPort.class);
        service.configureGovernedMetricCache(cache);
        service.configureGovernedMetricPorts(hot, sql, "prometheus");
        Instant to = Instant.parse("2026-12-02T00:00:00Z");
        Instant from = to.minus(Duration.ofDays(7));
        Instant at = to.minus(Duration.ofDays(2));
        String metricId = "RUN-011";
        String system = "mbank-demo";
        MetricQuery query = catalog.governQuery(metricId, null, from, to, "5m", Map.of(),
                BackendMetricCatalog.QueryWindow.DEMO_7D).withGrantedSystemKeys(List.of(system));
        when(hot.query(query)).thenReturn(MetricQueryResult.unavailable(query, "prometheus"));
        when(sql.query(query)).thenReturn(new MetricQueryResult(metricId, query.canonicalName(), "5m",
                List.of(new MetricPoint(at, 7.0, null, null, null, null, null, Map.of(), system)),
                MetricDataStatus.STALE, at, Duration.between(at, to).toSeconds(), "sql"));

        try {
            var result = service.queryGovernedDemo7dBatch(Map.of(metricId, query)).get(metricId);
            assertThat(result.source()).isEqualTo("sql-fallback");
            assertThat(result.status()).isEqualTo(MetricDataStatus.STALE);
            assertThat(result.sourceUpdatedAt()).isEqualTo(at);
            assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(7.0);
            verify(hot).query(query);
            verify(sql).query(query);
            verifyNoInteractions(cache);
        } finally {
            service.shutdownGovernedBatchExecutor();
        }
    }

    @Test
    void demoWeekDerivedOperandsRetainBothTheDateRangeAndAuthorizationWithoutCacheWrites() throws Exception {
        BackendMetricCatalog catalog = spy(new BackendMetricCatalog());
        String targetId = "GOV-002";
        String system = "mbank-demo";
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode target = mapper.valueToTree(catalog.describe(targetId));
        target.put("status", "AVAILABLE");
        target.put("instrument", "DERIVED");
        target.putNull("minimumSampleCount");
        target.put("derivedFormula", "ONE_MINUS_RATIO");
        target.putArray("derivedSourceIds").add("RUN-011");
        doReturn(mapper.treeToValue(target, BackendMetricCatalog.MetricDescriptor.class)).when(catalog).describe(targetId);
        MetricsQueryService service = service(catalog);
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        service.configureGovernedMetricCache(cache);
        Instant to = Instant.parse("2026-12-02T00:00:00Z");
        Instant from = to.minus(Duration.ofDays(7));
        Instant sample = to.minus(Duration.ofMinutes(1));
        MetricQuery query = catalog.governQuery(targetId, null, from, to, "5m", Map.of(),
                BackendMetricCatalog.QueryWindow.DEMO_7D).withGrantedSystemKeys(List.of(system));

        service.configureGovernedMetricPorts(q -> { throw new AssertionError("No hot read for SQL configuration"); }, q -> {
            assertThat(q.metricId()).isEqualTo("RUN-011");
            assertThat(q.from()).isEqualTo(from);
            assertThat(q.to()).isEqualTo(to);
            assertThat(q.window()).isEqualTo("5m");
            assertThat(q.readableSystemKeys()).containsExactly(system);
            assertThat(q.systemKey()).isEqualTo(system);
            return pointResult(q, sample, 0.25, 4.0, "sql");
        }, "sql");

        try {
            MetricQueryResult result = service.queryGovernedDemo7dBatch(Map.of(targetId, query)).get(targetId);
            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(result.points()).singleElement().satisfies(point -> {
                assertThat(point.value()).isEqualTo(0.75);
                assertThat(point.systemKey()).isEqualTo(system);
            });
            verifyNoInteractions(cache);
        } finally {
            service.shutdownGovernedBatchExecutor();
        }
    }

    @Test
    void scopedAdmissionLatencyAndGaugePreferPersistedSamplesWithoutDroppingHotOnlySystems() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        MetricQueryPort hot = mock(MetricQueryPort.class);
        MetricQueryPort sql = mock(MetricQueryPort.class);
        service.configureGovernedMetricPorts(hot, sql, "prometheus");
        Instant end = Instant.parse("2026-12-02T05:05:00Z");
        for (String id : List.of("USG-003", "RUN-017", "RUN-003", "RUN-006")) {
            MetricQuery query = catalog.governQuery(id, null, end.minusSeconds(300), end, "5m", Map.of())
                    .withGrantedSystemKeys(List.of("demo-a", "demo-b"));
            MetricQuery a = query.withSystemKey("demo-a");
            MetricQuery b = query.withSystemKey("demo-b");
            MetricQuery implicit = query.withGrantedSystemKeys(List.of("demo-a"));
            when(sql.query(implicit)).thenReturn(fresh(implicit, "sql", 1.0));
            assertThat(service.queryGoverned(implicit).source()).isEqualTo("sql");
            when(sql.query(implicit)).thenReturn(new MetricQueryResult(id, implicit.canonicalName(), "5m",
                    fresh(implicit, "sql", 1.0).points(), MetricDataStatus.STALE, end, 3600, "sql"));
            MetricQueryResult aged = service.queryGoverned(implicit);
            assertThat(aged.status()).isEqualTo(MetricDataStatus.STALE);
            assertThat(aged.points()).singleElement().extracting(MetricPoint::value).isEqualTo(1.0);
            when(sql.query(a)).thenReturn(fresh(a, "sql", 1.0));
            when(sql.query(b)).thenReturn(MetricQueryResult.noData(b, "sql"));
            when(hot.query(b)).thenReturn(fresh(b, "prometheus", 2.0));
            assertThat(service.queryGoverned(a).points()).singleElement()
                    .extracting(MetricPoint::value).isEqualTo(1.0);
            assertThat(service.queryGoverned(b).points()).singleElement()
                    .extracting(MetricPoint::value).isEqualTo(2.0);
        }
    }

    @Test
    void handoffReadsExactScopedFactsInsteadOfTheHotFirstScrapeOrItsCachedZero() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        MetricQueryPort hot = mock(MetricQueryPort.class);
        MetricQueryPort sql = mock(MetricQueryPort.class);
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        service.configureGovernedMetricPorts(hot, sql, "prometheus");
        service.configureGovernedMetricCache(cache);
        Instant end = Instant.parse("2026-12-02T05:05:00Z");
        String bank = "mobile-bank-jiuwen-java";
        String spring = "mbank-demo";
        MetricQuery query = catalog.governQuery("BUS-001", null, end.minusSeconds(300), end, "5m",
                Map.of("channel", "app")).withGrantedSystemKeys(List.of(bank, spring));
        MetricQuery bankQuery = query.withSystemKey(bank);
        MetricQuery springQuery = query.withSystemKey(spring);
        when(sql.query(bankQuery)).thenReturn(fresh(bankQuery, "sql", 1.0));
        when(sql.query(springQuery)).thenReturn(MetricQueryResult.noData(springQuery, "sql"));

        assertThat(service.queryGoverned(bankQuery).points()).singleElement()
                .extracting(MetricPoint::value).isEqualTo(1.0);
        assertThat(service.queryGoverned(springQuery).status()).isEqualTo(MetricDataStatus.NO_DATA);
        verify(sql).query(bankQuery);
        verify(sql).query(springQuery);
        verifyNoInteractions(hot, cache);
    }

    @Test
    void configuredNativeCohortDoesNotFallbackToAnUnpairedHotOrSqlRatio() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        ReflectionTestUtils.setField(service, "nativeRunCohortQuery",
                new NativeRunCohortQuery(null, java.util.Set.of("mbank-demo", "mobile-bank-jiuwen-java")));
        service.configureGovernedMetricPorts(query -> {
            throw new AssertionError("native AGT-002 must not fall through to Prometheus");
        }, query -> {
            throw new AssertionError("native AGT-002 must not derive an unpaired SQL ratio");
        }, "prometheus");
        Instant to = Instant.parse("2026-12-01T21:20:00Z");
        MetricQuery query = catalog.governQuery("AGT-002", null, to.minusSeconds(600), to, "5m", Map.of())
                .withGrantedSystemKeys(List.of("mbank-demo", "mobile-bank-jiuwen-java"));
        MetricQueryResult result = service.queryGoverned(query);
        assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
        assertThat(result.points()).isEmpty();
        assertThat(result.sourceStates()).containsEntry("mbank-demo", MetricDataStatus.WAITING_SOURCE)
                .containsEntry("mobile-bank-jiuwen-java", MetricDataStatus.WAITING_SOURCE);
    }

    @Test
    void sdkRootCohortKeepsOtherGrantedSystemsOnTheirSqlPath() {
        String bank = "mobile-bank-jiuwen-java";
        String spring = "mbank-demo";
        long toMs = System.currentTimeMillis() - 1000;
        Instant to = Instant.ofEpochMilli(toMs);
        var db = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("controlled-ddl/sdk-root-cohort-v1.sql")).execute(db);
        var jdbc = new JdbcTemplate(db);
        jdbc.update("insert into obs_sdk_root_source_coverage values(?,?,?,?,?,?,?,?,?,false)",
                bank, "router", "owner", "epoch", toMs - 300_000, toMs, toMs + 300_000, "roster", 1);
        jdbc.update("insert into obs_sdk_root_lifecycle_fact values(?,?,?,?,?,?,false)",
                bank, "root", toMs - 2000, toMs - 1000, "SUCCESS", "terminal");
        String prefix = "observability.metrics.sdk-root-cohort.";
        var env = new MockEnvironment().withProperty(prefix + "system-key", bank)
                .withProperty(prefix + "agent-id", "router").withProperty(prefix + "source-owner", "owner")
                .withProperty(prefix + "epoch", "epoch").withProperty(prefix + "max-proof-age-ms", "600000")
                .withProperty("BANK_ROOT_COHORT_SIGNING_KEY", Base64.getEncoder().encodeToString(new byte[32]));
        var cohort = new SdkRootCohortQuery(jdbc, new DataSourceTransactionManager(db), env);
        var catalog = new BackendMetricCatalog();
        var service = service(catalog);
        ReflectionTestUtils.setField(service, "sdkRootCohortQuery", cohort);
        service.configureGovernedMetricPorts(q -> { throw new AssertionError("Unexpected hot query"); }, q -> {
            assertThat(q.readableSystemKeys()).containsExactly(spring);
            return fresh(q, "sql", 0.75);
        }, "sql");
        MetricQuery both = catalog.governQuery("AGT-002", null, to.minusSeconds(300), to, "5m", Map.of())
                .withGrantedSystemKeys(List.of(spring, bank));

        assertThat(service.queryGoverned(both.withSystemKey(spring)).points())
                .singleElement().extracting(MetricPoint::value).isEqualTo(0.75);
        assertThat(service.queryGoverned(both.withSystemKey(bank)).points())
                .singleElement().extracting(MetricPoint::value).isEqualTo(1.0);
        MetricQueryResult combined = service.queryGoverned(both);
        assertThat(combined.source()).isEqualTo("scoped-derived");
        assertThat(combined.sourceStates()).containsExactlyInAnyOrderEntriesOf(
                Map.of(spring, MetricDataStatus.FRESH, bank, MetricDataStatus.FRESH));
        assertThat(combined.points()).extracting(MetricPoint::systemKey).containsExactlyInAnyOrder(spring, bank);
        assertThat(combined.points()).extracting(MetricPoint::value).containsExactlyInAnyOrder(0.75, 1.0);

        jdbc.update("update obs_sdk_root_source_coverage set covered_through=? where system_key=?", toMs - 1, bank);
        assertThat(service.queryGoverned(both.withSystemKey(bank)).status()).isEqualTo(MetricDataStatus.NO_DATA);
        MetricQueryResult partial = service.queryGoverned(both);
        // A system with a valid value keeps the merged result FRESH; the empty system keeps its own state.
        assertThat(partial.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(partial.sourceStates()).containsExactlyInAnyOrderEntriesOf(
                Map.of(spring, MetricDataStatus.FRESH, bank, MetricDataStatus.NO_DATA));
        assertThat(partial.points()).singleElement().extracting(MetricPoint::systemKey).isEqualTo(spring);
    }

    @Test
    void sqlDenominatorWithoutTerminalSourceDoesNotReachUiAsFreshZero() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Instant at = Instant.parse("2026-11-08T04:00:00Z");
        for (String id : List.of("AGT-002", "REL-005")) {
            MetricsQueryService service = service(catalog);
            String denominator = id.equals("AGT-002") ? "AGT-001" : "REL-016";
            service.configureGovernedMetricPorts(q -> MetricQueryResult.noData(q, "prometheus"), q -> {
                if (q.metricId().equals(denominator)) return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                        List.of(new MetricPoint(at,4.0,null,null,null,null,null,Map.of())),MetricDataStatus.FRESH,at,0,"sql");
                return MetricQueryResult.noData(q,"sql");
            }, "sql");
            MetricQueryResult result = service.queryGoverned(catalog.governQuery(id,null,at,at,"5m",Map.of()));
            assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
            assertThat(result.points()).isEmpty();
        }
    }

    @Test
    void sqlKnownCompletedBucketStillProvidesObservedZeroErrorRate() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Instant at = Instant.parse("2026-11-08T04:00:00Z");
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(q -> MetricQueryResult.noData(q,"prometheus"), q -> {
            if (q.metricId().equals("REL-016")) return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                    List.of(new MetricPoint(at,4.0,null,null,null,null,null,Map.of())),MetricDataStatus.FRESH,at,0,"sql");
            if (q.metricId().equals("RUN-002") && "completed".equals(q.tags().get("result")))
                return new MetricQueryResult(q.metricId(),q.canonicalName(),q.window(),
                    List.of(new MetricPoint(at,100.0,4.0,400.0,null,null,null,Map.of())),MetricDataStatus.FRESH,at,0,"sql");
            return MetricQueryResult.noData(q,"sql");
        },"sql");
        MetricQueryResult result=service.queryGoverned(catalog.governQuery("REL-005",null,at,at,"5m",Map.of()));
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
    }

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
        MetricQuery base = query();
        MetricQuery query = new MetricQuery("RUN-002", "ai.agent.turn.server.duration", base.from(), base.to(), base.window(), Map.of());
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

    @Test
    void run005RangeContractBypassesOldCacheAndPreservesSummary() {
        MetricQuery q=query();
        var summary=new com.observability.metrics.MetricRangeSummary(1,"NOT_ENABLED","NOT_ENABLED",q.from(),q.to(),null,
                null,null,null,null,-1,null,"sql-range-summary-v1","ms","RANGE_MEAN_OVER_RECEIVED_SAMPLES",false,"整范围可复算样本数");
        var cache=mock(CachedMetricQueryService.class);var service=service();
        service.configureGovernedMetricPorts(ignored->MetricQueryResult.unavailable(q,"prometheus"),
                ignored->fresh(q,"sql").withRangeSummary(summary),"sql");
        service.configureGovernedMetricCache(cache);
        assertThat(service.queryGoverned(q).rangeSummary()).isEqualTo(summary);verifyNoInteractions(cache);
    }

    @Test
    void authoritativeProjectionBypassesCacheToAvoidStaleWindowSemantics() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery query = catalog.governQuery(
                "USG-017", null,
                Instant.parse("2026-09-14T00:00:00Z"),
                Instant.parse("2026-09-15T00:00:00Z"),
                "5m", Map.of());
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        when(cache.query(eq(query), any())).thenReturn(fresh(query, "redis-cache", 1.0));
        AtomicBoolean projectionCalled = new AtomicBoolean(false);
        MetricQueryPort projection = ignored -> {
            projectionCalled.set(true);
            return fresh(ignored, "business-event", 2.0);
        };
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(
                ignored -> MetricQueryResult.noData(ignored, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "prometheus");
        service.configureBusinessEventFunnelQueryPort(projection);
        service.configureGovernedMetricCache(cache);

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(projectionCalled).isTrue();
        assertThat(result.source()).isEqualTo("business-event");
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(2.0);
        verifyNoInteractions(cache);
    }

    @Test
    void derivedMetricBypassesCacheAfterRuleSemanticsChange() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery query = catalog.governQuery(
                "AGT-002", null,
                Instant.parse("2026-09-14T00:00:00Z"),
                Instant.parse("2026-09-15T00:00:00Z"),
                "5m", Map.of());
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        when(cache.query(eq(query), any())).thenReturn(fresh(query, "redis-cache", 0.99));
        AtomicBoolean prometheusCalled = new AtomicBoolean(false);
        MetricQueryPort prometheus = ignored -> {
            prometheusCalled.set(true);
            return fresh(ignored, "prometheus", 0.75);
        };
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(
                prometheus,
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "prometheus");
        service.configureGovernedMetricCache(cache);

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(prometheusCalled).isTrue();
        assertThat(result.source()).isEqualTo("prometheus");
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(0.75);
        verifyNoInteractions(cache);
    }

    @Test
    void derivedFallbackUsesOneHotSourceForItsOperandsInsteadOfMixingRedisAndPrometheus() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Instant at = Instant.parse("2026-09-14T00:05:00Z");
        MetricQuery query = catalog.governQuery(
                "AGT-002", null, at.minusSeconds(300), at, "5m", Map.of());
        CachedMetricQueryService cache = mock(CachedMetricQueryService.class);
        when(cache.query(any(), any())).thenAnswer(invocation -> {
            MetricQuery cachedQuery = invocation.getArgument(0);
            return pointResult(cachedQuery, at,
                    "AGT-001".equals(cachedQuery.metricId()) ? 100.0 : 1.0,
                    1.0, "redis-cache");
        });
        java.util.Set<String> prometheusCalls = new java.util.LinkedHashSet<>();
        MetricQueryPort prometheus = source -> {
            prometheusCalls.add(source.metricId() + ":" + source.tags().getOrDefault("result", ""));
            if ("AGT-002".equals(source.metricId())) {
                return MetricQueryResult.noData(source, "prometheus");
            }
            if ("AGT-001".equals(source.metricId())) {
                return pointResult(source, at, 10.0, 10.0, "prometheus");
            }
            if ("RUN-002".equals(source.metricId())
                    && "completed".equals(source.tags().get("result"))) {
                return pointResult(source, at, 8.0, 8.0, "prometheus");
            }
            return MetricQueryResult.noData(source, "prometheus");
        };
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(prometheus, null, "prometheus");
        service.configureGovernedMetricCache(cache);

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(prometheusCalls).contains("AGT-002:", "RUN-002:completed", "AGT-001:");
        assertThat(result.source()).startsWith("sql-derived:");
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(0.8);
        verifyNoInteractions(cache);
    }

    @Test
    void catalogWaitingExternalMetricsShortCircuitAllRealtimePorts() {
        AtomicBoolean portCalled = new AtomicBoolean(false);
        MetricQueryPort port = ignored -> {
            portCalled.set(true);
            return fresh(ignored, "unexpected");
        };
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(port, port, "prometheus");
        for (String id : List.of("QLT-003", "GOV-001", "GOV-008")) {
            MetricQuery query = catalog.governQuery(
                    id, null,
                    Instant.parse("2026-08-25T09:59:00Z"),
                    Instant.parse("2026-08-25T10:04:00Z"),
                    "5m", Map.of());

            MetricQueryResult result = service.queryGoverned(query);

            assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_EXTERNAL);
            assertThat(result.points()).isEmpty();
            assertThat(result.source()).isEqualTo("catalog");
        }
        assertThat(portCalled).isFalse();
    }

    @Test
    void catalogWaitingSourceShortCircuitsAllRealtimePorts() {
        AtomicBoolean portCalled = new AtomicBoolean(false);
        MetricQueryPort port = ignored -> {
            portCalled.set(true);
            return fresh(ignored, "unexpected");
        };
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(port, port, "prometheus");

        for (String id : List.of("GOV-006", "RUN-021", "RUN-026", "USG-009", "USG-010")) {
            MetricQuery query = catalog.governQuery(
                    id, null,
                    Instant.parse("2026-08-25T09:59:00Z"),
                    Instant.parse("2026-08-25T10:04:00Z"),
                    "5m", Map.of());

            MetricQueryResult result = service.queryGoverned(query);

            assertThat(result.status()).isEqualTo(MetricDataStatus.WAITING_SOURCE);
            assertThat(result.points()).isEmpty();
            assertThat(result.source()).isEqualTo("catalog");
        }
        assertThat(portCalled).isFalse();
    }

    @Test
    void bus008UsesAuthoritativeBusinessEventProjectionInsteadOfGenericDerivation() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery query = catalog.governQuery(
                "BUS-008", null,
                Instant.parse("2026-09-10T09:00:00Z"),
                Instant.parse("2026-09-10T10:00:00Z"),
                "5m", Map.of());
        AtomicBoolean projectionCalled = new AtomicBoolean(false);
        MetricQueryPort projection = ignored -> {
            projectionCalled.set(true);
            return fresh(ignored, "business-event", 0.42);
        };
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(
                ignored -> MetricQueryResult.noData(ignored, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "prometheus");
        service.configureBusinessEventFunnelQueryPort(projection);

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(projectionCalled).isTrue();
        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).isEqualTo("business-event");
    }

    @Test
    void availableBusinessOutcomeMetricsReachProjectionPort() {
        AtomicBoolean portCalled = new AtomicBoolean(false);
        MetricQueryPort port = ignored -> {
            portCalled.set(true);
            return "BUS-003".equals(ignored.metricId())
                    ? fresh(ignored, "business-event", 0.42)
                    : fresh(ignored, "business-event");
        };
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(port, port, "prometheus");
        service.configureBusinessEventFunnelQueryPort(port);

        for (String id : List.of("BUS-002", "BUS-003")) {
            MetricQuery query = catalog.governQuery(
                    id, null,
                    Instant.parse("2026-08-25T09:59:00Z"),
                    Instant.parse("2026-08-25T10:04:00Z"),
                    "5m", Map.of());

            MetricQueryResult result = service.queryGoverned(query);

            assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
            assertThat(result.source()).isEqualTo("business-event");
        }
        assertThat(portCalled).isTrue();
    }

    @Test
    void availableMetricWithoutPointsIsNoDataAndBatchIsolatesSiblingFailure() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(query -> {
            if (query.metricId().equals("RUN-003")) {
                throw new IllegalStateException("source detail must not escape");
            }
            return new MetricQueryResult(
                    query.metricId(), query.canonicalName(), query.window(), List.of(),
                    MetricDataStatus.WAITING_SOURCE, null, -1, "prometheus");
        }, null, "prometheus");
        Map<String, MetricQuery> queries = new java.util.LinkedHashMap<>();
        for (String id : List.of("RUN-002", "RUN-003")) {
            queries.put(id, catalog.governQuery(
                    id, null,
                    Instant.parse("2026-08-25T09:59:00Z"),
                    Instant.parse("2026-08-25T10:04:00Z"),
                    "5m", Map.of()));
        }

        Map<String, MetricQueryResult> results = service.queryGovernedBatch(queries);

        assertThat(results.get("RUN-002").status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(results.get("RUN-003").status()).isEqualTo(MetricDataStatus.UNAVAILABLE);
        assertThat(results).containsOnlyKeys("RUN-002", "RUN-003");
    }

    @Test
    void staleRecordingRuleFallsBackToSqlDerivedRatio() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Instant at = Instant.parse("2026-09-13T08:00:00Z");
        MetricQuery agt002 = catalog.governQuery("AGT-002", null, at.minusSeconds(300), at, "5m", Map.of());
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(query -> {
            if ("AGT-002".equals(query.metricId())) {
                return new MetricQueryResult(
                        query.metricId(), query.canonicalName(), query.window(),
                        List.of(new MetricPoint(at.minusSeconds(3600), 1.0, null, null, null, null, null, Map.of())),
                        MetricDataStatus.STALE, at.minusSeconds(3600), 3600, "prometheus");
            }
            return MetricQueryResult.noData(query, "prometheus");
        }, query -> {
            if ("AGT-001".equals(query.metricId())) {
                return new MetricQueryResult(
                        query.metricId(), query.canonicalName(), query.window(),
                        List.of(new MetricPoint(at, 10.0, 10.0, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH, at, 0, "sql");
            }
            if ("RUN-002".equals(query.metricId()) && "completed".equals(query.tags().get("result"))) {
                return new MetricQueryResult(
                        query.metricId(), query.canonicalName(), query.window(),
                        List.of(new MetricPoint(at, 120.0, 8.0, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH, at, 0, "sql");
            }
            return MetricQueryResult.noData(query, "sql");
        }, "prometheus");

        MetricQueryResult result = service.queryGoverned(agt002);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).startsWith("sql-derived:");
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.8);
    }

    @Test
    void skillLoadRatioFallbackUsesAnActualSqlExecutionDeltaWhenPrometheusIncreaseIsZero() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        Instant at = Instant.parse("2026-11-30T11:24:34Z");
        String bank = "mobile-bank-jiuwen-java";
        MetricQuery skill = catalog.governQuery("AGT-019", null, at.minusSeconds(300), at, "5m", Map.of())
                .withGrantedSystemKeys(List.of(bank)).withSystemKey(bank);
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(query -> "AGT-016".equals(query.metricId())
                ? new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(),
                    List.of(new MetricPoint(at, 0.0, null, null, null, null, null, Map.of())),
                    MetricDataStatus.FRESH, at, 0, "prometheus")
                : MetricQueryResult.noData(query, "prometheus"),
                query -> "AGT-016".equals(query.metricId())
                    ? new MetricQueryResult(query.metricId(), query.canonicalName(), query.window(),
                        List.of(new MetricPoint(at, 1.0, null, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH, at, 0, "sql")
                    : MetricQueryResult.noData(query, "sql"),
                "prometheus");

        MetricQueryResult result = service.queryGoverned(skill);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.source()).startsWith("sql-derived:");
        assertThat(result.points()).singleElement().extracting(MetricPoint::value).isEqualTo(0.0);
    }

    @Test
    void invalidFreshPercentageIsFailedClosedBeforeItReachesTheUi() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery query = catalog.governQuery(
                "AGT-002", null,
                Instant.parse("2026-09-13T07:55:00Z"),
                Instant.parse("2026-09-13T08:00:00Z"),
                "5m", Map.of());
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(
                ignored -> new MetricQueryResult(
                        ignored.metricId(), ignored.canonicalName(), ignored.window(),
                        List.of(new MetricPoint(
                                Instant.parse("2026-09-13T08:00:00Z"),
                                1.3333, null, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH,
                        Instant.parse("2026-09-13T08:00:00Z"), 0, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "prometheus");

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
    }

    @Test
    void invalidHistoricalPercentageDoesNotHideLaterValidObservations() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricQuery query = catalog.governQuery(
                "AGT-002", null,
                Instant.parse("2026-09-14T00:00:00Z"),
                Instant.parse("2026-09-15T00:00:00Z"),
                "5m", Map.of());
        MetricsQueryService service = service(catalog);
        service.configureGovernedMetricPorts(
                ignored -> new MetricQueryResult(
                        ignored.metricId(), ignored.canonicalName(), ignored.window(),
                        List.of(
                                new MetricPoint(
                                        Instant.parse("2026-09-14T23:55:00Z"),
                                        1.3333, null, null, null, null, null, Map.of()),
                                new MetricPoint(
                                        Instant.parse("2026-09-15T00:00:00Z"),
                                        1.0, null, null, null, null, null, Map.of())),
                        MetricDataStatus.FRESH,
                        Instant.parse("2026-09-15T00:00:00Z"), 0, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "prometheus");

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.FRESH);
        assertThat(result.points()).singleElement()
                .extracting(MetricPoint::value)
                .isEqualTo(1.0);
    }

    @Test
    void rel018UsesPersistedFactsEvenWhenPrometheusHasAScrapedZero() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        Instant to = Instant.now();
        MetricQuery target = catalog.governQuery("REL-018", null, to.minusSeconds(300), to, "5m", Map.of())
                .withGrantedSystemKeys(List.of("mbank-demo"));
        MetricQueryPort hot = mock(MetricQueryPort.class);
        when(hot.query(any())).thenReturn(new MetricQueryResult("REL-018", target.canonicalName(), "5m",
                List.of(new MetricPoint(to, 0d, null, null, null, null, null, Map.of())),
                MetricDataStatus.FRESH, to, 0L, "prometheus"));
        service.configureGovernedMetricPorts(hot, source -> {
            double value = com.observability.metrics.LlmLifecycleProjection.RAW_CALL_FAILED_METRIC_ID
                    .equals(source.metricId()) ? 1d : 3d;
            return new MetricQueryResult(source.metricId(), source.canonicalName(), "5m",
                    List.of(new MetricPoint(to, value, null, null, null, null, null, Map.of())),
                    MetricDataStatus.FRESH, to, 0L, "sql-private-raw");
        }, "prometheus");

        assertThat(service.queryGoverned(target).points()).singleElement()
                .satisfies(point -> assertThat(point.value()).isEqualTo(1d / 3d));
        verifyNoInteractions(hot);
    }

    @Test
    void sqlModeDoesNotDeriveRel018FromLlmCallSpansWhenRawFactsAreAbsent() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SpanRepository spans = mock(SpanRepository.class);
        Instant to = Instant.now();
        Instant from = to.minusSeconds(600);
        MetricsQueryService service = new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                spans,
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class),
                catalog,
                new DerivedMetricEvaluator(),
                new MetricThresholdEvaluator());
        service.configureGovernedMetricPorts(
                ignored -> MetricQueryResult.noData(ignored, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "sql");
        MetricQuery query = catalog.governQuery("REL-018", null, from, to, "5m", Map.of()).withGrantedSystemKeys(List.of("mbank-demo"));

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
        verifyNoInteractions(spans);
    }

    @Test
    void sqlModeDoesNotPresentSpanDerivedRel018AsStaleRawData() {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        SpanRepository spans = mock(SpanRepository.class);
        Instant to = Instant.now().minusSeconds(1_800);
        Instant from = to.minusSeconds(600);
        MetricsQueryService service = new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                spans,
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class),
                catalog,
                new DerivedMetricEvaluator(),
                new MetricThresholdEvaluator());
        service.configureGovernedMetricPorts(
                ignored -> MetricQueryResult.noData(ignored, "prometheus"),
                ignored -> MetricQueryResult.noData(ignored, "sql"),
                "sql");
        MetricQuery query = catalog.governQuery("REL-018", null, from, to, "5m", Map.of()).withGrantedSystemKeys(List.of("mbank-demo"));

        MetricQueryResult result = service.queryGoverned(query);

        assertThat(result.status()).isEqualTo(MetricDataStatus.NO_DATA);
        assertThat(result.points()).isEmpty();
        verifyNoInteractions(spans);
    }

    @Test
    void batchConcurrencyIsBoundedAtEightWorkers() throws Exception {
        BackendMetricCatalog catalog = new BackendMetricCatalog();
        MetricsQueryService service = service(catalog);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        CountDownLatch firstWave = new CountDownLatch(8);
        CountDownLatch release = new CountDownLatch(1);
        service.configureGovernedMetricPorts(query -> {
            int current = active.incrementAndGet();
            maximum.accumulateAndGet(current, Math::max);
            firstWave.countDown();
            try {
                release.await(3, TimeUnit.SECONDS);
                return MetricQueryResult.noData(query, "prometheus");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", exception);
            } finally {
                active.decrementAndGet();
            }
        }, null, "prometheus");
        Map<String, MetricQuery> queries = new java.util.LinkedHashMap<>();
        catalog.listCatalog().stream()
                .filter(entry -> entry.status() == BackendMetricCatalog.ImplementationStatus.AVAILABLE)
                .filter(entry -> !"DERIVED".equals(entry.instrument()))
                .limit(12)
                .forEach(entry -> queries.put(entry.metricId(), catalog.governQuery(
                        entry.metricId(), null,
                        Instant.parse("2026-08-25T09:59:00Z"),
                        Instant.parse("2026-08-25T10:04:00Z"),
                        "5m", Map.of())));

        CompletableFuture<Map<String, MetricQueryResult>> batch = CompletableFuture.supplyAsync(
                () -> service.queryGovernedBatch(queries));
        try {
            assertThat(firstWave.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(maximum.get()).isEqualTo(8);
            release.countDown();
            assertThat(batch.get(5, TimeUnit.SECONDS)).hasSize(12);
        } finally {
            release.countDown();
            service.shutdownGovernedBatchExecutor();
        }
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

    private MetricsQueryService service(BackendMetricCatalog catalog) {
        return new MetricsQueryService(
                mock(RedisMetricsService.class),
                mock(MetricsAggRepository.class),
                mock(RedisMetricsSnapshotRepository.class),
                mock(SpanRepository.class),
                new ObjectMapper(),
                mock(AIInsightsService.class),
                mock(TraceQueryService.class),
                catalog,
                new DerivedMetricEvaluator(),
                new MetricThresholdEvaluator());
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
        return fresh(query, source, 420.0);
    }

    private MetricQueryResult fresh(MetricQuery query, String source, double value) {
        Instant time = Instant.parse("2026-08-25T10:04:00Z");
        String sys = query.systemKey() != null ? query.systemKey()
                : (query.hasResolvedSystemScope() && query.readableSystemKeys().size() == 1
                        ? query.readableSystemKeys().get(0) : null);
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(time, value, 40.0, 16_800.0,
                250.0, 780.0, 1_100.0, Map.of(), sys)),
                MetricDataStatus.FRESH, time, 0, source);
    }

    private static MetricQueryResult pointResult(
            MetricQuery query, Instant time, double value, double count, String source) {
        String sys = query.systemKey() != null ? query.systemKey()
                : (query.hasResolvedSystemScope() && query.readableSystemKeys().size() == 1
                        ? query.readableSystemKeys().get(0) : null);
        return new MetricQueryResult(
                query.metricId(), query.canonicalName(), query.window(),
                List.of(new MetricPoint(time, value, count, null,
                        null, null, null, Map.of(), sys)),
                MetricDataStatus.FRESH, time, 0, source);
    }
    @Test
    void fixedSixBypassDirtyCacheAndTrendBeforeBothSingleAndBatchReads() {
        var catalog = new BackendMetricCatalog();
        var service = service(catalog);
        var exact = mock(com.observability.metrics.FixedBatchQuery.class);
        var hot = mock(MetricQueryPort.class);
        var fallback = mock(MetricQueryPort.class);
        var cache = mock(CachedMetricQueryService.class);
        when(cache.query(any(),any())).thenThrow(new AssertionError("dirty cache"));
        service.configureGovernedMetricCache(cache);
        service.configureGovernedMetricPorts(hot, fallback, "prometheus");
        ReflectionTestUtils.setField(service,"fixedBatch",exact);
        var queries = new java.util.LinkedHashMap<String,MetricQuery>();
        var answers = new java.util.LinkedHashMap<String,MetricQueryResult>();
        Instant end = Instant.parse("2026-12-01T00:00:00Z");
        for (String id : List.of("RUN-011","RUN-012","RUN-014","RUN-024","REL-016","REL-001")) {
            var q = catalog.governQuery(id,null,end.minusSeconds(300),end,"5m",Map.of())
                    .withGrantedSystemKeys(List.of("mbank-demo"));
            queries.put(id,q);
            var reading = MetricQueryResult.waitingSource(q,"fixed-batch/uncovered");
            answers.put(id, reading);
            when(exact.supports(q)).thenReturn(true);
            when(exact.query(q)).thenReturn(reading);
            assertThat(service.queryGoverned(q)).isEqualTo(reading);
        }
        when(exact.queryAll(List.copyOf(queries.values()))).thenReturn(answers);
        assertThat(service.queryGovernedBatch(queries)).isEqualTo(answers);
        verify(exact).queryAll(List.copyOf(queries.values()));
        verifyNoInteractions(cache,hot,fallback);
    }
}
