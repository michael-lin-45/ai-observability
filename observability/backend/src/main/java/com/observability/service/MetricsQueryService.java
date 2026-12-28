package com.observability.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.observability.dto.RealtimeMetricsVO;
import com.observability.dto.TrendVO;
import com.observability.model.MetricsAgg;
import com.observability.model.SpanEntity;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BackendMetricCatalog.QueryWindow;
import com.observability.metrics.BusinessEventFunnelQuery;
import com.observability.metrics.SatisfactionFunnelQueryAdapter;
import com.observability.metrics.DerivedMetricEvaluator;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.CachedMetricQueryService;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.FixedBatchQuery;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryPort;
import com.observability.metrics.SdkRootCohortQuery;
import com.observability.metrics.NativeRunCohortQuery;
import com.observability.metrics.SettledTurnCohortQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.MetricThresholdEvaluator;
import com.observability.metrics.RecordingRuleDerivedQuery;
import com.observability.metrics.MetricThresholdStatus;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.RedisMetricsSnapshotRepository;
import com.observability.repository.SpanRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 指标查询服务 — Redis 实时 + H2 历史
 */
@Slf4j
@Service
public class MetricsQueryService {

    private final RedisMetricsService redisMetrics;
    private final MetricsAggRepository metricsAggRepository;
    private final RedisMetricsSnapshotRepository snapshotRepository;
    private final SpanRepository spanRepository;
    private final ObjectMapper objectMapper;
    private final AIInsightsService aiInsightsService;
    private final TraceQueryService traceQueryService;
    private final BackendMetricCatalog metricCatalog;
    private final DerivedMetricEvaluator derivedMetricEvaluator;
    private final MetricThresholdEvaluator thresholdEvaluator;
    private final RecordingRuleDerivedQuery recordingRuleDerivedQuery;
    private final com.observability.metrics.CrossSystemMetricAggregator crossSystemMetricAggregator =
            new com.observability.metrics.CrossSystemMetricAggregator();
    /** Per-item wait ceiling in queryGovernedBatch; HTTP layer timeouts are the first line of defence. */
    private static final Duration BATCH_ITEM_WAIT_LIMIT = Duration.ofSeconds(60);
    private final ExecutorService governedBatchExecutor = Executors.newFixedThreadPool(
            8,
            new java.util.concurrent.ThreadFactory() {
                private final AtomicInteger sequence = new AtomicInteger();

                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(
                            runnable, "metric-query-batch-" + sequence.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }
            });
    private MetricQueryPort prometheusMetricQueryPort;
    private MetricQueryPort sqlMetricQueryPort;
    @Autowired(required = false)
    private SdkRootCohortQuery sdkRootCohortQuery;
    // Persisted settled-turn facts are the current source for RUN-016 / AGT-002.
    @Autowired(required = false)
    private SettledTurnCohortQuery settledTurnCohortQuery;
    // Legacy reverse pull; only answers for systems whose roster reader is still configured.
    @Autowired(required = false)
    private NativeRunCohortQuery nativeRunCohortQuery;
    private MetricQueryPort businessEventFunnelQueryPort;
    private MetricQueryPort satisfactionFunnelQueryPort;
    private CachedMetricQueryService governedMetricCache;
    @Autowired(required = false)
    private FixedBatchQuery fixedBatch;
    /** Request-local memo within a single queryGovernedBatch call; avoids re-scanning identical physical operands. */
    private final ThreadLocal<java.util.concurrent.ConcurrentHashMap<MetricQuery, MetricQueryResult>> batchPhysicalMemo = new ThreadLocal<>();
    private String governedQuerySource = "prometheus";
    private boolean legacyRealtimeWarmupEnabled;
    @Autowired(required = false)
    private com.observability.ingest.SourceCapabilityRegistry sourceCapabilities;

    /** H2 回退节流：距上次回退至少 60s 才再次执行 */
    private volatile long lastFallbackMs = 0L;

    /** 错误率缓存：基于 H2 spans 真实计算，60s 节流避免每次 3s 轮询都做 COUNT */
    private volatile long lastErrorRateMs = 0L;
    private volatile double cachedErrorRate = 0.0;

    /** Agent 分层调用数缓存：基于 H2 spans 真实计数（operation_name 前缀），60s 节流 */
    private volatile long lastAgentCallMs = 0L;
    private volatile long cachedL0 = 0L;
    private volatile long cachedL1 = 0L;
    private volatile long cachedL2 = 0L;

    /** 基于 H2 spans 推导的 TTFT / E2E 时延百分位兜底缓存（60s 节流，避免无实时流量时反复全表扫描） */
    private volatile long lastSpanLatencyMs = 0L;
    private volatile long cachedTtftP50 = 0L;
    private volatile long cachedTtftP95 = 0L;
    private volatile long cachedTtftP99 = 0L;
    private volatile boolean cachedTtftValid = false;
    private volatile double cachedE2eAvg = 0.0;
    private volatile double cachedE2eP50 = 0.0;
    private volatile double cachedE2eP95 = 0.0;
    private volatile double cachedE2eP99 = 0.0;
    private volatile boolean cachedE2eValid = false;

    /**
     * 旧版 /metrics/realtime 首查预热。
     *
     * <p>稳定 ID 指标全景已使用受治理查询链路；Redis 只是可丢热层，因此默认不在
     * 应用启动时触发这条 Redis-first 的兼容路径。仍使用旧大屏且已部署 Redis 的环境
     * 可以通过 observability.metrics.legacy-realtime-warmup.enabled=true 显式开启。</p>
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void warmupRealtimeOnStartup() {
        if (!legacyRealtimeWarmupEnabled) {
            return;
        }
        Thread warmup = new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                getRealtime();
                log.info("[MetricsQuery] realtime warmup completed in {}ms", System.currentTimeMillis() - t0);
            } catch (Exception e) {
                log.warn("[MetricsQuery] realtime warmup skipped errorType={}",
                        e.getClass().getSimpleName());
            }
        }, "realtime-warmup");
        warmup.setDaemon(true);
        warmup.start();
    }

    @Autowired
    void configureLegacyRealtimeWarmup(
            @Value("${observability.metrics.legacy-realtime-warmup.enabled:false}") boolean enabled) {
        this.legacyRealtimeWarmupEnabled = enabled;
    }

    public MetricsQueryService(
            RedisMetricsService redisMetrics,
            MetricsAggRepository metricsAggRepository,
            RedisMetricsSnapshotRepository snapshotRepository,
            SpanRepository spanRepository,
            ObjectMapper objectMapper,
            AIInsightsService aiInsightsService,
            TraceQueryService traceQueryService) {
        this(redisMetrics, metricsAggRepository, snapshotRepository, spanRepository,
                objectMapper, aiInsightsService, traceQueryService, null, null, null);
    }

    @Autowired
    public MetricsQueryService(
            RedisMetricsService redisMetrics,
            MetricsAggRepository metricsAggRepository,
            RedisMetricsSnapshotRepository snapshotRepository,
            SpanRepository spanRepository,
            ObjectMapper objectMapper,
            AIInsightsService aiInsightsService,
            TraceQueryService traceQueryService,
            BackendMetricCatalog metricCatalog,
            DerivedMetricEvaluator derivedMetricEvaluator,
            MetricThresholdEvaluator thresholdEvaluator) {
        this.redisMetrics = redisMetrics;
        this.metricsAggRepository = metricsAggRepository;
        this.snapshotRepository = snapshotRepository;
        this.spanRepository = spanRepository;
        this.objectMapper = objectMapper;
        this.aiInsightsService = aiInsightsService;
        this.traceQueryService = traceQueryService;
        this.metricCatalog = metricCatalog;
        this.derivedMetricEvaluator = derivedMetricEvaluator;
        this.thresholdEvaluator = thresholdEvaluator;
        this.recordingRuleDerivedQuery = metricCatalog != null && derivedMetricEvaluator != null
                ? new RecordingRuleDerivedQuery(metricCatalog, derivedMetricEvaluator)
                : null;
    }

    /**
     * Optional governed query ports keep the legacy realtime/dashboard constructor stable.
     * The source choice is configuration, not a controller or application-code branch.
     */
    @Autowired
    void configureGovernedMetricPorts(
            @Qualifier("prometheusMetricQueryAdapter") MetricQueryPort prometheusMetricQueryPort,
            @Qualifier("sqlMetricQueryAdapter") MetricQueryPort sqlMetricQueryPort,
            @Value("${observability.metrics.query-source:prometheus}") String governedQuerySource) {
        this.prometheusMetricQueryPort = prometheusMetricQueryPort;
        this.sqlMetricQueryPort = sqlMetricQueryPort;
        this.governedQuerySource = governedQuerySource;
    }

    @Autowired(required = false)
    void configureBusinessEventFunnelQueryPort(
            @Qualifier("businessEventFunnelQueryAdapter") MetricQueryPort businessEventFunnelQueryPort) {
        this.businessEventFunnelQueryPort = businessEventFunnelQueryPort;
    }

    @Autowired(required = false)
    void configureSatisfactionFunnelQueryPort(
            @Qualifier("satisfactionFunnelQueryAdapter") MetricQueryPort satisfactionFunnelQueryPort) {
        this.satisfactionFunnelQueryPort = satisfactionFunnelQueryPort;
    }

    @Autowired(required = false)
    void configureGovernedMetricCache(CachedMetricQueryService governedMetricCache) {
        this.governedMetricCache = governedMetricCache;
    }

    /** Stable-ID metric query with explicit SQL fallback when the hot layer is unavailable. */
    public MetricQueryResult queryGoverned(MetricQuery query) {
        return queryGoverned(query, new LinkedHashSet<>(), QueryWindow.STANDARD);
    }

    private MetricQueryResult queryGoverned(MetricQuery query, Set<String> derivationStack, QueryWindow queryWindow) {
        BackendMetricCatalog.MetricDescriptor descriptor = metricCatalog == null
                ? null
                : metricCatalog.describe(query.metricId());
        MetricQueryResult catalogState = catalogState(query, descriptor);
        if (catalogState != null) {
            return crossSystemMetricAggregator.aggregate(query, descriptor, catalogState);
        }
        if (fixedBatch != null && fixedBatch.supports(query) && derivationStack.isEmpty()) {
            return applyThreshold(descriptor, fixedBatch.query(query));
        }
        if ((usesSettledTurnCohort(query) || usesSdkRootCohort(query) || usesNativeRunCohort(query))
                && query.systemKey() == null && query.readableSystemKeys().size() > 1) {
            MetricQueryResult merged = com.observability.metrics.ScopedMetricQueryResults.queryEachSystem(query,
                    scoped -> queryGoverned(scoped, derivationStack, queryWindow)).withSource("scoped-derived");
            merged = crossSystemMetricAggregator.aggregate(query, descriptor, merged);
            return applyThreshold(descriptor, merged);
        }
        if (descriptor != null
                && descriptor.instrument() == MetricInstrument.DERIVED
                && !descriptor.derivedSourceIds().isEmpty()
                && !RecordingRuleDerivedQuery.supports(query.metricId())
                && derivedMetricEvaluator != null
                && derivedMetricEvaluator.resolveFormula(
                        descriptor.derivedFormula(), descriptor.derivedSourceIds()).isPresent()) {
            if(query.hasResolvedSystemScope() && query.systemKey()==null) {
                MetricQueryResult merged = com.observability.metrics.ScopedMetricQueryResults.queryEachSystem(query,
                        scoped -> evaluateDerived(scoped, descriptor, derivationStack, queryWindow));
                merged = crossSystemMetricAggregator.aggregate(query, descriptor, merged);
                return applyThreshold(descriptor, merged);
            }
            MetricQueryResult derivedResult = evaluateDerived(query, descriptor, derivationStack, queryWindow);
            return crossSystemMetricAggregator.aggregate(query, descriptor, derivedResult);
        }
        MetricQueryResult result = queryPhysical(query, descriptor, derivationStack, queryWindow);
        result = com.observability.metrics.ScopedMetricQueryResults.verifyPointsWithinScope(query, result);
        result = normalizeNoData(query, result);
        if (sourceCapabilities != null) result = sourceCapabilities.applyMetricAbsence(query, result);
        result = failClosedInvalidPercent(query, descriptor, result);
        result = crossSystemMetricAggregator.aggregate(query, descriptor, result);
        return applyThreshold(descriptor, result);
    }

    private MetricQueryResult queryPhysical(
            MetricQuery query,
            BackendMetricCatalog.MetricDescriptor descriptor,
            Set<String> derivationStack,
            QueryWindow queryWindow) {
        // First positive scrape is a baseline for question counters. Scraped five-minute
        // gauge maxima also need not be the instantaneous in-flight count. Prefer the
        // scoped persisted input when available; retain the hot route for other producers.
        // For first-visible and vector latency the initial scrape can omit a full timer sample.
        if (("USG-003".equals(query.metricId()) || "RUN-017".equals(query.metricId())
                || "RUN-003".equals(query.metricId()) || "RUN-006".equals(query.metricId()))
                && query.hasResolvedSystemScope() && query.readableSystemKeys().size() == 1 && sqlMetricQueryPort != null
                && "5m".equals(query.window()) && "prometheus".equalsIgnoreCase(governedQuerySource)) {
            MetricQueryResult facts = sqlMetricQueryPort.query(query);
            // Aging must change freshness only, never the measured total or the last gauge.
            if (!isEmptyResult(facts) && (facts.status() == MetricDataStatus.FRESH
                    || facts.status() == MetricDataStatus.STALE)) return facts;
        }
        if ("BUS-001".equals(query.metricId())) {
            // The first positive Prometheus scrape supplies a baseline, not an increment.
            // The persisted OTLP facts retain the source window and temporality.
            return requirePort(sqlMetricQueryPort, query, "sql").query(query);
        }
        // Projection-backed metrics carry period semantics that can change as
        // the event window advances. Do not let a Redis entry created under a
        // previous rolling-window implementation resurrect those semantics.
        // The same rule applies to derived metrics: a cache entry can outlive
        // a recording-rule/formula correction and reintroduce an invalid
        // percentage such as the former 133.33% AGT-002 value.
        // Demo week reads go directly to their ordinary source without writing long-range cache entries.
        if (queryWindow == QueryWindow.DEMO_7D
                || usesSettledTurnCohort(query) || usesSdkRootCohort(query)
                || usesNativeRunCohort(query) || "RUN-005".equals(query.metricId())
                // V1 range evidence bypasses historical cache payloads until cache compatibility
                // is separately verified. Keep authorization and the configured source route.
                || isAuthoritativeProjectionMetric(query)
                || (descriptor != null && descriptor.instrument() == MetricInstrument.DERIVED)
                // A derived fallback must read every operand from its hot/SQL
                // query path. Otherwise one operand can come from stale Redis
                // while another comes from Prometheus, producing a ratio from
                // mixed snapshots.
                || (derivationStack != null && !derivationStack.isEmpty())) {
            return queryGovernedUncached(query, derivationStack, queryWindow);
        }
        if (governedMetricCache != null) {
            return governedMetricCache.query(query, () -> queryGovernedUncached(query, derivationStack, queryWindow));
        }
        return queryGovernedUncached(query, derivationStack, queryWindow);
    }

    private boolean usesSdkRootCohort(MetricQuery query) {
        return sdkRootCohortQuery != null && "sql".equalsIgnoreCase(governedQuerySource)
                && "AGT-002".equals(query.metricId()) && query.hasResolvedSystemScope()
                && query.readableSystemKeys().contains(sdkRootCohortQuery.systemKey());
    }

    private boolean usesSettledTurnCohort(MetricQuery query) {
        return settledTurnCohortQuery != null && settledTurnCohortQuery.covers(query);
    }

    private boolean usesNativeRunCohort(MetricQuery query) {
        return nativeRunCohortQuery != null && nativeRunCohortQuery.covers(query);
    }

    private MetricQueryResult queryGovernedUncached(MetricQuery query, Set<String> derivationStack, QueryWindow queryWindow) {
        var memo = batchPhysicalMemo.get();
        if (memo != null) {
            MetricQueryResult reused = memo.get(query);
            if (reused != null) {
                return reused;
            }
        }
        MetricQueryResult computed = computeGovernedUncached(query, derivationStack, queryWindow);
        if (memo != null && computed != null) {
            memo.putIfAbsent(query, computed);
        }
        return computed;
    }

    private MetricQueryResult computeGovernedUncached(MetricQuery query, Set<String> derivationStack, QueryWindow queryWindow) {
        if (usesSettledTurnCohort(query)) {
            return settledTurnCohortQuery.query(query);
        }
        if (usesSdkRootCohort(query)) {
            return sdkRootCohortQuery.query(query);
        }
        if (usesNativeRunCohort(query)) {
            return nativeRunCohortQuery.query(query);
        }
        if ("RUN-016".equals(query.metricId())) {
            // The settled-turn facts live in the platform database, so an empty window is NO_DATA,
            // never "waiting for a bank process to expose its memory".
            return MetricQueryResult.noData(query, "settled-turn-push-v1");
        }
        // The business/feedback projections are authoritative for their stable
        // IDs.  Even NO_DATA is meaningful here (there is no valid fact yet);
        // never fall through to an old Prometheus series or Redis cache that
        // could resurrect the pre-migration semantics.
        if (isAuthoritativeProjectionMetric(query)) {
            MetricQueryResult projected = queryProjectionPorts(query);
            if (projected != null) {
                return projected;
            }
        }
        if ("REL-018".equals(query.metricId())) {
            // Scrapes cannot distinguish a pre-existing cumulative total from the first
            // failure in this window. Use the same paired OTLP facts in every query mode.
            return recordingRuleDerivedQuery == null
                    ? MetricQueryResult.noData(query, "sql-derived:private-raw")
                    : recordingRuleDerivedQuery.evaluate(query, source -> queryLlmLifecycle(source.metricId(), source));
        }
        if ("AGT-018".equals(query.metricId())) {
            // A terminal-only hot series cannot establish the started population.
            var derived = derivedRecordingFallback(query, null, derivationStack, queryWindow);
            return derived != null ? derived : MetricQueryResult.noData(query, "sql-private-raw");
        }
        if ("sql".equalsIgnoreCase(governedQuerySource) || !"5m".equals(query.window())) {
            MetricQueryResult projected = queryProjectionPorts(query);
            if (projected != null) {
                return projected;
            }
            MetricQueryResult sqlResult = requirePort(sqlMetricQueryPort, query, "sql").query(query);
            MetricQueryResult derived = derivedRecordingFallback(query, sqlResult, derivationStack, queryWindow);
            return derived != null ? derived : sqlResult;
        }
        MetricQueryResult hot = requirePort(prometheusMetricQueryPort, query, "prometheus").query(query);
        boolean needsFallback = needsSourceFallback(hot);
        if (needsFallback) {
            MetricQueryResult projected = queryProjectionPorts(query);
            if (projected != null) {
                return projected;
            }
        }
        if (!needsFallback || sqlMetricQueryPort == null) {
            MetricQueryResult derived = derivedRecordingFallback(query, hot, derivationStack, queryWindow);
            return derived != null ? derived : hot;
        }
        MetricQueryResult fallback = sqlMetricQueryPort.query(query);
        if (isEmptyResult(fallback)) {
            MetricQueryResult derived = derivedRecordingFallback(query, hot, derivationStack, queryWindow);
            return derived != null ? derived : hot;
        }
        return fallback.withSource("sql-fallback");
    }

    private static boolean needsSourceFallback(MetricQueryResult hot) {
        if (hot == null || hot.status() == null) {
            return true;
        }
        return switch (hot.status()) {
            case UNAVAILABLE, WAITING_SOURCE, NO_DATA, STALE -> true;
            default -> false;
        };
    }

    private static boolean isEmptyResult(MetricQueryResult result) {
        return result == null
                || result.points() == null
                || result.points().isEmpty()
                || result.status() == MetricDataStatus.WAITING_SOURCE
                || result.status() == MetricDataStatus.NO_DATA
                || result.status() == MetricDataStatus.UNAVAILABLE;
    }

    private MetricQueryResult derivedRecordingFallback(
            MetricQuery query,
            MetricQueryResult current,
            Set<String> derivationStack,
            QueryWindow queryWindow) {
        if (recordingRuleDerivedQuery == null
                || query == null
                || !RecordingRuleDerivedQuery.supports(query.metricId())) {
            return null;
        }
        if (current != null
                && current.status() == MetricDataStatus.FRESH
                && current.points() != null
                && !current.points().isEmpty()) {
            return null;
        }
        Set<String> stack = derivationStack == null ? new LinkedHashSet<>() : derivationStack;
        if (!stack.add(query.metricId())) {
            return null;
        }
        try {
            MetricQueryResult derived = recordingRuleDerivedQuery.evaluatePerSystem(query, source -> {
                if (RecordingRuleDerivedQuery.isRawSource(source.metricId())) {
                    return queryLlmLifecycle(source.metricId(), source);
                }
                if (("AGT-018".equals(query.metricId()) || "AGT-019".equals(query.metricId()))
                        && "AGT-016".equals(source.metricId())
                        && sqlMetricQueryPort != null) {
                    // Use the same SQL facts as the load failures. A newly observed
                    // Prometheus series can have increase=0 while SQL has a real delta.
                    return sqlMetricQueryPort.query(source);
                }
                return queryGoverned(source, stack, queryWindow);
            });
            if (isUsableDerivedResult(derived)) {
                return derived;
            }
            // Prom 瞬时不可用时不要把派生空窗显示成「数据不可用」
            if (current != null && current.status() == MetricDataStatus.UNAVAILABLE && derived != null) {
                return derived;
            }
            return null;
        } finally {
            stack.remove(query.metricId());
        }
    }

    /**
     * A derived series remains useful when its latest source sample is outside
     * the freshness window: the caller can render the value and curve together
     * with the STALE status. Treating STALE as empty made an otherwise valid
     * series disappear from the dashboard.
     */
    private static boolean isUsableDerivedResult(MetricQueryResult result) {
        return result != null
                && (result.status() == MetricDataStatus.FRESH
                || result.status() == MetricDataStatus.STALE)
                && result.points() != null
                && !result.points().isEmpty();
    }

    /** SQL-only source for REL-018's persisted private counter operands. */
    private MetricQueryResult queryLlmLifecycle(String rawMetricId, MetricQuery query) {
        if (query == null || !RecordingRuleDerivedQuery.isRawSource(rawMetricId) || sqlMetricQueryPort == null) {
            return MetricQueryResult.noData(query, "sql-private-raw");
        }
        List<String> readable = query.readableSystemKeys();
        if (readable.isEmpty()) {
            return MetricQueryResult.noData(query, "sql-private-raw");
        }
        try {
            return sqlMetricQueryPort.query(query);
        } catch (RuntimeException exception) {
            log.debug("[MetricsQuery] private lifecycle raw-fact query failed errorType={}",
                    exception.getClass().getSimpleName());
            return MetricQueryResult.empty(query, MetricDataStatus.UNAVAILABLE, "sql-private-raw");
        }
    }

    private MetricQueryResult queryProjectionPorts(MetricQuery query) {
        if (query != null && SatisfactionFunnelQueryAdapter.supports(query.metricId())
                && satisfactionFunnelQueryPort != null) {
            return satisfactionFunnelQueryPort.query(query);
        }
        if (query != null && BusinessEventFunnelQuery.supports(query.metricId())
                && businessEventFunnelQueryPort != null) {
            return businessEventFunnelQueryPort.query(query);
        }
        for (MetricQueryPort port : new MetricQueryPort[] {
                businessEventFunnelQueryPort, satisfactionFunnelQueryPort}) {
            if (port == null) {
                continue;
            }
            MetricQueryResult projected = port.query(query);
            if (projected != null && (isAuthoritativeProjectionMetric(query)
                    || !projected.points().isEmpty())) {
                return projected;
            }
        }
        return null;
    }

    private static boolean isAuthoritativeProjectionMetric(MetricQuery query) {
        return query != null
                && (BusinessEventFunnelQuery.supports(query.metricId())
                || SatisfactionFunnelQueryAdapter.supports(query.metricId()));
    }

    /** Bounded, order-preserving batch query with per-item failure isolation. */
    public Map<String, MetricQueryResult> queryGovernedBatch(Map<String, MetricQuery> requested) {
        return queryGovernedBatch(requested, QueryWindow.STANDARD);
    }

    public Map<String, MetricQueryResult> queryGovernedDemo7dBatch(Map<String, MetricQuery> requested) {
        return queryGovernedBatch(requested, QueryWindow.DEMO_7D);
    }

    private Map<String, MetricQueryResult> queryGovernedBatch(Map<String, MetricQuery> requested,
                                                              QueryWindow queryWindow) {
        int limit = metricCatalog == null ? 128 : Math.max(1, metricCatalog.listCatalog().size());
        if (requested == null || requested.isEmpty() || requested.size() > limit) {
            throw new IllegalArgumentException("Metric batch must contain 1 to catalog-size unique IDs");
        }
        LinkedHashMap<String, MetricQuery> queries = new LinkedHashMap<>();
        requested.forEach((metricId, query) -> {
            if (metricId == null || query == null || !metricId.equals(query.metricId())) {
                throw new IllegalArgumentException("Metric batch identity is invalid");
            }
            if (queryWindow == QueryWindow.DEMO_7D) {
                metricCatalog.validateQueryWindow(query.from(), query.to(), query.window(), queryWindow);
            }
            queries.putIfAbsent(metricId, query);
        });
        Map<String, MetricQueryResult> exact = fixedBatch == null ? Map.of()
                : metricCatalog.withStablePublication(() -> fixedResults(queries));
        var batchMemo = new java.util.concurrent.ConcurrentHashMap<MetricQuery, MetricQueryResult>();
        LinkedHashMap<String, CompletableFuture<MetricQueryResult>> futures = new LinkedHashMap<>();
        queries.forEach((metricId, query) -> futures.put(metricId, exact.containsKey(metricId)
                ? CompletableFuture.completedFuture(exact.get(metricId)) : CompletableFuture.supplyAsync(() -> {
            batchPhysicalMemo.set(batchMemo);
            try {
                return queryWindow == QueryWindow.STANDARD
                        ? queryGoverned(query)
                        : queryGoverned(query, new LinkedHashSet<>(), queryWindow);
            } catch (RuntimeException exception) {
                log.warn("[MetricsQuery] Batch item failed metricId={} errorType={}",
                        metricId, exception.getClass().getSimpleName());
                return MetricQueryResult.unavailable(query, "batch-query");
            } finally {
                batchPhysicalMemo.remove();
            }
        }, governedBatchExecutor)));
        LinkedHashMap<String, MetricQueryResult> results = new LinkedHashMap<>();
        futures.forEach((metricId, future) -> {
            try {
                results.put(metricId, future.get(BATCH_ITEM_WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS));
            } catch (TimeoutException timeout) {
                future.cancel(true);
                log.warn("[MetricsQuery] Batch item timed out metricId={}", metricId);
                results.put(metricId, MetricQueryResult.unavailable(queries.get(metricId), "batch-timeout"));
            } catch (ExecutionException failure) {
                log.warn("[MetricsQuery] Batch item errored metricId={} errorType={}",
                        metricId, failure.getCause() == null
                                ? "unknown" : failure.getCause().getClass().getSimpleName());
                results.put(metricId, MetricQueryResult.unavailable(queries.get(metricId), "batch-query"));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                results.put(metricId, MetricQueryResult.unavailable(queries.get(metricId), "batch-interrupted"));
            }
        });
        return Collections.unmodifiableMap(results);
    }

    private Map<String,MetricQueryResult> fixedResults(Map<String,MetricQuery> queries) {
        var results = new LinkedHashMap<String,MetricQueryResult>();
        var eligible = new java.util.ArrayList<MetricQuery>();
        for (var q : queries.values()) {
            if (!fixedBatch.supports(q)) continue;
            var state = catalogState(q, metricCatalog.describe(q.metricId()));
            if (state == null) eligible.add(q);
            else results.put(q.metricId(), state);
        }
        if (!eligible.isEmpty()) fixedBatch.queryAll(eligible).forEach((id, result) ->
                results.put(id, applyThreshold(metricCatalog.describe(id), result)));
        return results;
    }

    private MetricQueryResult catalogState(
            MetricQuery query,
            BackendMetricCatalog.MetricDescriptor descriptor) {
        if (descriptor == null) {
            return null;
        }
        MetricQueryResult state=switch (descriptor.status()) {
            case WAITING_SOURCE -> MetricQueryResult.waitingSource(query, "catalog");
            case WAITING_EVALUATION -> MetricQueryResult.waitingEvaluation(query, "catalog");
            case WAITING_EXTERNAL -> MetricQueryResult.waitingExternal(query, "catalog");
            case AVAILABLE, PROXY, ALIAS -> null;
        };
        if(state!=null && query.hasResolvedSystemScope()) {
            Map<String,MetricDataStatus> systems=new java.util.TreeMap<>();
            for(String system:query.readableSystemKeys()) systems.put(system,state.status());
            state=state.withSourceStates(systems);
        }
        return state;
    }

    private MetricQueryResult evaluateDerived(
            MetricQuery target,
            BackendMetricCatalog.MetricDescriptor descriptor,
            Set<String> derivationStack,
            QueryWindow queryWindow) {
        if (derivedMetricEvaluator == null) {
            return MetricQueryResult.notImplemented(target, "catalog");
        }
        java.util.Optional<DerivedMetricEvaluator.Formula> formula =
                derivedMetricEvaluator.resolveFormula(
                        descriptor.derivedFormula(), descriptor.derivedSourceIds());
        if (formula.isEmpty() || !derivationStack.add(target.metricId())) {
            return MetricQueryResult.notImplemented(target, "catalog");
        }
        try {
            List<MetricQueryResult> sources = new ArrayList<>();
            for (String sourceId : descriptor.derivedSourceIds()) {
                BackendMetricCatalog.MetricDescriptor sourceDescriptor = metricCatalog.describe(sourceId);
                LinkedHashMap<String, String> sourceTags = new LinkedHashMap<>();
                target.tags().forEach((key, value) -> {
                    if (sourceDescriptor.allowedTags().contains(key)) {
                        sourceTags.put(key, value);
                    }
                });
                MetricQuery sourceQuery = metricCatalog.governQuery(
                        sourceId, null, target.from(), target.to(), target.window(), sourceTags, queryWindow)
                        // Operands read under the caller's own range; a derived metric must never
                        // widen the scope of the metric it is composed from (R-41, I-14).
                        .inheritSystemScopeFrom(target);
                sources.add(queryGoverned(sourceQuery, derivationStack, queryWindow));
            }
            MetricQueryResult result = derivedMetricEvaluator.evaluate(
                    formula.orElseThrow(), target, sources, descriptor.minimumSampleCount());
            result = failClosedInvalidPercent(target, descriptor, result);
            return applyThreshold(descriptor, result);
        } finally {
            derivationStack.remove(target.metricId());
        }
    }

    private MetricQueryResult normalizeNoData(MetricQuery query, MetricQueryResult result) {
        if (result == null) {
            return MetricQueryResult.unavailable(query, "metric-query");
        }
        if (result.points().isEmpty()
                && (result.status() == MetricDataStatus.FRESH
                || result.status() == MetricDataStatus.WAITING_SOURCE)) {
            Map<String, MetricDataStatus> states = retainedSystemStates(query, result);
            states.replaceAll((system, state) -> state == MetricDataStatus.FRESH
                    ? MetricDataStatus.NO_DATA : state);
            return MetricQueryResult.empty(query, states.isEmpty() ? MetricDataStatus.NO_DATA
                    : com.observability.metrics.ScopedMetricQueryResults.strongest(states.values()), result.source())
                    .withSourceStates(states);
        }
        return result;
    }

    /**
     * Percent display units are canonical fractions in the governed catalog.
     * A source value outside [0, 1] is an invalid observation, not a value to
     * clamp or format.  Remove invalid historical points so they cannot hide
     * later valid observations in a long range; if no valid point remains,
     * fail closed at the API boundary so every consumer sees NO_DATA.
     */
    private MetricQueryResult failClosedInvalidPercent(
            MetricQuery query,
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult result) {
        if (descriptor == null
                || !"%".equals(descriptor.displayUnit())
                || result == null
                || result.points() == null
                || result.points().isEmpty()) {
            return result;
        }
        List<MetricPoint> validPoints = result.points().stream()
                .filter(point -> isValidPercentValue(point.value()))
                .toList();
        if (validPoints.size() == result.points().size()) {
            return result;
        }
        int invalidCount = result.points().size() - validPoints.size();
        log.warn("[MetricsQuery] metricId={} filtered invalid percent points={} source={}",
                query.metricId(), invalidCount, result.source());
        Map<String, MetricDataStatus> states = retainedSystemStates(query, result);
        Instant invalidatedAt = null;
        for (String system : states.keySet()) {
            List<MetricPoint> original = result.points().stream()
                    .filter(point -> system.equals(pointSystem(query, point))).toList();
            List<MetricPoint> valid = validPoints.stream()
                    .filter(point -> system.equals(pointSystem(query, point))).toList();
            if (valid.isEmpty()) {
                if (!original.isEmpty() || states.get(system) == MetricDataStatus.FRESH) {
                    states.put(system, MetricDataStatus.NO_DATA);
                }
            } else {
                Instant latestOriginal = latestPointAt(original);
                Instant latestValid = latestPointAt(valid);
                if (latestOriginal != null && latestValid != null && latestOriginal.isAfter(latestValid)) {
                    states.put(system, com.observability.metrics.ScopedMetricQueryResults.strongest(
                            List.of(states.get(system), MetricDataStatus.STALE)));
                    if (invalidatedAt == null || latestValid.isBefore(invalidatedAt)) invalidatedAt = latestValid;
                }
            }
        }
        if (validPoints.isEmpty()) {
            return MetricQueryResult.empty(
                    query, states.isEmpty() ? MetricDataStatus.NO_DATA
                            : com.observability.metrics.ScopedMetricQueryResults.strongest(states.values()),
                    "invalid-percent:" + String.valueOf(result.source())).withSourceStates(states);
        }

        Instant latestValidAt = validPoints.stream()
                .map(MetricPoint::timestamp)
                .filter(java.util.Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(null);
        boolean latestObservationWasInvalid = result.sourceUpdatedAt() != null
                && latestValidAt != null
                && result.sourceUpdatedAt().isAfter(latestValidAt);
        MetricDataStatus status = latestObservationWasInvalid
                ? MetricDataStatus.STALE
                : result.status();
        Instant sourceUpdatedAt = latestObservationWasInvalid
                ? latestValidAt
                : result.sourceUpdatedAt();
        long freshnessSeconds = latestObservationWasInvalid
                ? Math.max(0, java.time.Duration.between(latestValidAt, Instant.now()).toSeconds())
                : result.freshnessSeconds();
        if (!states.isEmpty()) {
            // A system with valid values decides the merged state. A's rejected latest
            // observation stays visible in A's own state instead of replacing B's fresh data.
            java.util.Set<String> reporting = new java.util.HashSet<>();
            for (MetricPoint point : validPoints) {
                String system = pointSystem(query, point);
                if (system != null) reporting.add(system);
            }
            status = com.observability.metrics.ScopedMetricQueryResults.overall(states, reporting);
            sourceUpdatedAt = result.sourceUpdatedAt();
            freshnessSeconds = result.freshnessSeconds();
            if (invalidatedAt != null && status != MetricDataStatus.FRESH) {
                if (sourceUpdatedAt == null || invalidatedAt.isBefore(sourceUpdatedAt)) sourceUpdatedAt = invalidatedAt;
                freshnessSeconds = Math.max(freshnessSeconds,
                        Math.max(0, java.time.Duration.between(invalidatedAt, Instant.now()).toSeconds()));
            }
        }
        return new MetricQueryResult(
                result.metricId(), result.canonicalName(), result.window(), validPoints,
                status, sourceUpdatedAt, freshnessSeconds,
                "invalid-percent-filtered:" + String.valueOf(result.source()),
                result.thresholdStatus(), states);
    }

    private static Map<String, MetricDataStatus> retainedSystemStates(MetricQuery query, MetricQueryResult result) {
        Map<String, MetricDataStatus> states = new java.util.TreeMap<>();
        if (query.hasResolvedSystemScope()) {
            for (String system : query.readableSystemKeys()) {
                states.put(system, result.sourceStates().getOrDefault(system, result.status()));
            }
        } else {
            // Legacy internal callers retain their existing result shape; no scope is invented.
            states.putAll(result.sourceStates());
        }
        return states;
    }

    private static String pointSystem(MetricQuery query, MetricPoint point) {
        if (point.systemKey() != null) return point.systemKey();
        if (point.tags().containsKey("system_key")) return point.tags().get("system_key");
        return query.systemKey();
    }

    private static Instant latestPointAt(List<MetricPoint> points) {
        return points.stream().map(MetricPoint::timestamp).filter(java.util.Objects::nonNull)
                .max(Instant::compareTo).orElse(null);
    }

    private static boolean isValidPercentValue(Double value) {
        return value == null || (Double.isFinite(value) && value >= 0.0 && value <= 1.0);
    }

    private static final Set<String> CUMULATIVE_SELECTED_PERIOD_RATIOS = Set.of(
            "USG-006", "USG-014", "USG-015", "USG-016", "USG-017",
            "BUS-003", "BUS-008", "BUS-012", "BUS-015", "BUS-017", "BUS-021",
            "QLT-023", "QLT-027", "QLT-031");

    private MetricQueryResult applyThreshold(
            BackendMetricCatalog.MetricDescriptor descriptor,
            MetricQueryResult result) {
        if (descriptor == null
                || thresholdEvaluator == null
                || result.status() != MetricDataStatus.FRESH) {
            return result.withThresholdStatus(MetricThresholdStatus.UNKNOWN);
        }
        // Any non-FULL cross-system result (PARTIAL, SPLIT_ONLY, WAITING, UNAVAILABLE, NO_DATA)
        // must NOT trigger global alert thresholds by falling back to raw points (Topic 87 §6, R7).
        if (result.coverage() != null && !"FULL".equals(result.coverage())) {
            return result.withThresholdStatus(MetricThresholdStatus.UNKNOWN);
        }
        Double value = "FULL".equals(result.coverage()) && result.aggregatedValue() != null
                ? result.aggregatedValue()
                : thresholdValue(descriptor, result.points());
        MetricThresholdStatus status = value == null
                ? MetricThresholdStatus.UNKNOWN
                : thresholdEvaluator.evaluate(thresholdEvaluator.from(descriptor), value);
        return result.withThresholdStatus(status);
    }

    private static Double thresholdValue(
            BackendMetricCatalog.MetricDescriptor descriptor,
            List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        if ("%".equals(descriptor.displayUnit())) {
            boolean cumulative = CUMULATIVE_SELECTED_PERIOD_RATIOS.contains(descriptor.canonicalMetricId())
                    || CUMULATIVE_SELECTED_PERIOD_RATIOS.contains(descriptor.requestedMetricId())
                    || BusinessEventFunnelQuery.usesSelectedPeriod(descriptor.canonicalMetricId());
            if (cumulative) {
                Instant latest = latestPointAt(points);
                if (latest == null) {
                    return null;
                }
                List<MetricPoint> latestPoints = points.stream()
                        .filter(point -> latest.equals(point.timestamp()))
                        .toList();
                Double weighted = weightedRatio(latestPoints);
                return weighted != null ? weighted : singleLatestValue(latestPoints);
            }
            Double weighted = weightedRatio(points);
            if (weighted != null) {
                return weighted;
            }
        } else if (descriptor.instrument() == MetricInstrument.TIMER) {
            Double weightedMean = weightedTimerMean(points);
            if (weightedMean != null) {
                return weightedMean;
            }
        }
        return singleLatestValue(points);
    }

    private static Double weightedRatio(List<MetricPoint> points) {
        double weightedSum = 0.0;
        double totalWeight = 0.0;
        int valuedCount = 0;
        for (MetricPoint point : points) {
            if (point == null || point.value() == null || !Double.isFinite(point.value())) {
                continue;
            }
            valuedCount++;
            if (point.count() == null || !Double.isFinite(point.count()) || point.count() <= 0.0) {
                return null;
            }
            weightedSum += point.value() * point.count();
            totalWeight += point.count();
        }
        return valuedCount > 0 && totalWeight > 0.0 ? weightedSum / totalWeight : null;
    }

    private static Double weightedTimerMean(List<MetricPoint> points) {
        double totalSum = 0.0;
        double totalCount = 0.0;
        int valuedCount = 0;
        for (MetricPoint point : points) {
            if (point == null || point.value() == null || !Double.isFinite(point.value())) {
                continue;
            }
            valuedCount++;
            if (point.count() == null || !Double.isFinite(point.count()) || point.count() <= 0.0
                    || point.sum() == null || !Double.isFinite(point.sum()) || point.sum() < 0.0) {
                return null;
            }
            totalSum += point.sum();
            totalCount += point.count();
        }
        return valuedCount > 0 && totalCount > 0.0 ? totalSum / totalCount : null;
    }

    private static Double singleLatestValue(List<MetricPoint> points) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        Instant latest = latestPointAt(points);
        if (latest == null) {
            return null;
        }
        List<Double> values = points.stream()
                .filter(point -> latest.equals(point.timestamp()))
                .map(MetricPoint::value)
                .filter(java.util.Objects::nonNull)
                .filter(Double::isFinite)
                .toList();
        return values.size() == 1 ? values.get(0) : null;
    }

    @jakarta.annotation.PreDestroy
    void shutdownGovernedBatchExecutor() {
        governedBatchExecutor.shutdownNow();
    }

    private MetricQueryPort requirePort(MetricQueryPort port, MetricQuery query, String source) {
        if (port != null) {
            return port;
        }
        return ignored -> MetricQueryResult.unavailable(query, source);
    }

    /**
     * 获取实时指标（Redis 热层，Redis 为空时回退到 H2 温层）
     *
     * 注意：H2 回退仅在 Redis 完全为空时触发，且带节流（至少间隔 60s），
     * 避免每次 3s 轮询都做全表扫描压垮连接池。
     */
    public RealtimeMetricsVO getRealtime() {
        Set<String> fallbackMetrics = new HashSet<>();
        long requestCount = redisMetrics.getRequestCount("6h");
        long errorCount = redisMetrics.getErrorCount("6h");
        long tokenInput = redisMetrics.getTokenCount("1m", "input");
        long tokenOutput = redisMetrics.getTokenCount("1m", "output");
        Map<String, Long> redisIntentDist = redisMetrics.getIntentDistribution();
        Map<String, Long> intentDistribution = getIntentDistributionWithFallback(redisIntentDist);
        if ((redisIntentDist == null || redisIntentDist.isEmpty()) && !intentDistribution.isEmpty()) fallbackMetrics.add("intentDistribution");
        long redisActiveSessions = redisMetrics.getActiveSessions();
        long activeSessions = getLongWithFallback("active_sessions", redisActiveSessions);
        if (redisActiveSessions == 0 && activeSessions > 0) fallbackMetrics.add("activeSessions");

        Instant h2From = Instant.now().minusSeconds(2 * 86400); // 最近 2d（与 H2 数据保留期一致，见数据清理）
        Instant h2To = Instant.now();

        // ── Token / Error：Redis 1m 为 0 时，每次查询都用 H2 累计最大值兜底 ──
        // 廉价 MAX 查询，不节流（避免大屏在无实时流量时反复闪 0）。
        // 注意：Core 重启会使 cumulative 计数器归零，故取窗口内 MAX（=真实累计总量）而非最后一行。
        if (tokenInput == 0) {
            long h2Input = getMaxMetricValue("llm.token.input", h2From, h2To);
            if (h2Input > 0) { tokenInput = h2Input; fallbackMetrics.add("tokenInput"); }
        }
        if (tokenOutput == 0) {
            long h2Output = getMaxMetricValue("llm.token.output", h2From, h2To);
            if (h2Output > 0) { tokenOutput = h2Output; fallbackMetrics.add("tokenOutput"); }
        }
        if (errorCount == 0) {
            long h2Err = getMaxMetricValue("llm.error.count", h2From, h2To);
            if (h2Err > 0) errorCount = h2Err;
        }

        // ── RequestCount / Intent分布 / Agent分层：较贵（span 全表扫描），保留 60s 节流 ──
        boolean needFallback = (requestCount == 0)
                && (System.currentTimeMillis() - lastFallbackMs > 60_000);
        if (needFallback) {
            lastFallbackMs = System.currentTimeMillis();
            if (requestCount == 0) {
                long h2Req = sumMetricValue("agent.intent.recognized", h2From, h2To);
                if (h2Req > 0) requestCount = h2Req;
            }
            if (intentDistribution == null || intentDistribution.isEmpty()) {
                intentDistribution = aggregateIntentDistribution(h2From, h2To);
            }

        }

        // agent 分层调用数：基于 H2 spans 真实计数（operation_name 前缀），避免 per-export 失真（第十五轮诊断）。
        // 60s 节流缓存（与 errorRate 同模式），避免每次 3s 轮询都做全表 COUNT。
        long[] agentCounts = getAgentCallCountsFromSpans();
        long countL0 = agentCounts[0];
        long countL1 = agentCounts[1];
        long countL2 = agentCounts[2];
        redisMetrics.setAgentCallCount("L0", countL0);
        redisMetrics.setAgentCallCount("L1", countL1);
        redisMetrics.setAgentCallCount("L2", countL2);

        // 基于 H2 spans 推导的 E2E/系统时延兜底（仅当 Redis/H2 快照均缺失时启用）。
        SpanDerivedLatency spanDerived = getTtftAndLatencyFromSpans();
        Map<String, Double> redisLatency = redisMetrics.getLatencyStats("1m");
        Map<String, Double> latencyStats = getLatencyStatsWithFallback("1m", redisLatency);
        if ((redisLatency == null || redisLatency.getOrDefault("avg", 0.0) == 0.0)
                && latencyStats.getOrDefault("avg", 0.0) == 0.0 && spanDerived.e2eValid) {
            latencyStats = Map.of("avg", spanDerived.e2eAvg, "p50", spanDerived.e2eP50, "p95", spanDerived.e2eP95, "p99", spanDerived.e2eP99);
            fallbackMetrics.add("latency");
        }
        double avgLatency = latencyStats.getOrDefault("avg", 0.0);
        double p50Latency = latencyStats.getOrDefault("p50", 0.0);
        double p95Latency = latencyStats.getOrDefault("p95", 0.0);
        double p99Latency = latencyStats.getOrDefault("p99", 0.0);

        RealtimeMetricsVO vo = new RealtimeMetricsVO(
                requestCount, errorCount, avgLatency,
                tokenInput, tokenOutput,
                intentDistribution, activeSessions, p50Latency, p95Latency, p99Latency
        );

        // ── Zone A: 系统健康 ──
        long redisDau = redisMetrics.getDau();
        vo.setDailyActiveUsers(getLongWithFallback("dau", redisDau));
        if (redisDau == 0) fallbackMetrics.add("dau");
        long redisOnline = redisMetrics.getOnlineUsers();
        vo.setRealtimeOnline(getLongWithFallback("online_users", redisOnline));
        if (redisOnline == 0) fallbackMetrics.add("onlineUsers");
        vo.setQps(requestCount / 21600.0);
        // Agent 分层调用数已基于 H2 spans 真实计数（countL0/L1/L2 为方法作用域变量，见上文节流块）
        vo.setAgentCallsL0(countL0);
        vo.setAgentCallsL1(countL1);
        vo.setAgentCallsL2(countL2);
        vo.setAgentCallCount(countL0 + countL1 + countL2);

        // ── Zone B: AI 性能 ──
        Map<String, Long> redisTTFT = redisMetrics.getTTFTStats("1m");
        Map<String, Long> ttftStats = getTTFTStatsWithFallback("1m", redisTTFT);
        if ((redisTTFT == null || redisTTFT.getOrDefault("p50", 0L) == 0)
                && ttftStats.getOrDefault("p50", 0L) == 0 && spanDerived.ttftValid) {
            ttftStats = Map.of("p50", spanDerived.ttftP50, "p95", spanDerived.ttftP95, "p99", spanDerived.ttftP99);
            fallbackMetrics.add("ttft");
        }
        vo.setTtftP50Ms(ttftStats.getOrDefault("p50", 0L));
        vo.setTtftP95Ms(ttftStats.getOrDefault("p95", 0L));
        vo.setTtftP99Ms(ttftStats.getOrDefault("p99", 0L));
        // 错误率改为基于 H2 spans 真实计算（errored / total），避免 Redis 计数器按「导出次数」累加导致比例失真（曾出现 366%）。
        // 始终为 0~1 之间的分数，前端 ×100 显示 2 位小数百分比。
        vo.setErrorRate(getErrorRateFromSpans());

        // ── Zone C: 语义质量 ──
        Double redisIntentAcc = redisMetrics.getIntentAccuracy();
        // P0-3 修复：Redis accuracy:intent 全库无写入方（永远 null）→ 改从 H2 agent.intent.accuracy 实时计算真实准确率（0-100）。
        // 仅在 Redis 也无值时回退到 H2；若 H2 仍无数据才标记为 fallback。
        Double intentAcc = redisIntentAcc != null
                ? redisIntentAcc
                : aiInsightsService.computeRuntimeIntentAgreement(
                        Instant.now().minusSeconds(6 * 3600), Instant.now());
        vo.setIntentAccuracy(intentAcc);
        if (intentAcc == null) fallbackMetrics.add("intentAccuracy");
        Double redisRewriteAcc = redisMetrics.getRewriteAccuracy();
        // C2 修复：Redis accuracy:rewrite 全库无写入方（永远 null）→ 改从 H2 agent.rewrite.accuracy 实时计算真实改写准确率（0-100）。
        Double rewriteAcc = redisRewriteAcc != null
                ? redisRewriteAcc
                : aiInsightsService.computeRewriteAccuracy(Instant.now().minusSeconds(6 * 3600), Instant.now());
        vo.setRewriteAccuracy(rewriteAcc);
        if (rewriteAcc == null) fallbackMetrics.add("rewriteAccuracy");
        // C3 修复：Redis reroute_rate 全库无写入方（永远 null）→ 改从 H2 agent.reroute.count 实时计算
        // REROUTE 比率 = rerouteCount / (countL0 + countL1) × 100（分母为 L0/L1 路由层调用数）。
        Double redisReroute = redisMetrics.getRerouteRate();
        double rerouteRate;
        long rerouteCount = aiInsightsService.computeRerouteCount(
                Instant.now().minusSeconds(6 * 3600), Instant.now()).longValue();
        if (redisReroute != null) {
            rerouteRate = redisReroute;
        } else if ((countL0 + countL1) > 0) {
            rerouteRate = Math.round(rerouteCount * 10000.0 / (countL0 + countL1)) / 100.0;
        } else {
            rerouteRate = 0.0;
        }
        vo.setRerouteRate(rerouteRate);
        if (redisReroute == null && rerouteCount == 0) fallbackMetrics.add("rerouteRate");
        // C4 修复：Redis business_completion 全库无写入方（永远 null）→ 改从 H2 agent.business.outcome
        // 实时计算业务完成率（success/(success+fail)×100，0-100）。与 C1/C2/C3 同构兜底。
        Double redisCompletion = redisMetrics.getBusinessCompletionRate();
        Double completionRate = redisCompletion != null
                ? redisCompletion
                : aiInsightsService.computeBusinessSuccessRate(
                        Instant.now().minusSeconds(6 * 3600), Instant.now());
        vo.setBusinessCompletionRate(completionRate);
        if (completionRate == null) fallbackMetrics.add("businessCompletion");

        // ── Zone C 分层（M3 显式分层，V23 seed 值，非生产真实，见任务分解 R3）──
        // 后端 agent.intent.accuracy 为综合口径，L0/L1 分层演示值由 V23 统一注入，
        // 前端 Zone C / 诊断摘要 4 卡据此显式展示「综合 + L0 / L1」与「改写 L1」。
        vo.setIntentAccuracyL0(null);
        vo.setIntentAccuracyL1(null);
        vo.setRewriteAccuracyL1(null);

        // ── Zone D: 业务效果 ──
        // D1 调整：业务转化率依赖外部业务系统（转化/到达语义）输入，Core 无该埋点，
        // 无法真实计算 → 与违规率(violationRate)一致，返回 null，前端展示"暂无"。
        vo.setBusinessConversionRate(null);
        // D2 violationRate：安全围栏系统未对接，Core 无违规语义埋点 → 暂无数据源，保持 null（前端展示"暂无"）。
        vo.setViolationRate(null);
        vo.setTransferToHumanRate(null); // P0 占位：转人工率暂无独立埋点

        // ── Agent 分布 ──
        Map<String, Long> agentDist = new java.util.LinkedHashMap<>();
        agentDist.put("l0Calls", vo.getAgentCallsL0());
        agentDist.put("l1Calls", vo.getAgentCallsL1());
        agentDist.put("l2Calls", vo.getAgentCallsL2());
        vo.setAgentDistribution(agentDist);

        // Set fallback tracking on VO
        vo.setFallbackMetrics(fallbackMetrics);
        vo.setUsingFallback(!fallbackMetrics.isEmpty());

        return vo;
    }

    /**
     * 解析指定窗口的 E2E/系统时延 P95，与大屏 getRealtime() 同源：
     * Redis 分位数优先，缺失时回退到基于 H2 spans 推导的 e2eP95。
     */
    public double getE2eP95Ms(String window) {
        Map<String, Double> redisLatency = redisMetrics.getLatencyStats(window);
        Map<String, Double> latencyStats = getLatencyStatsWithFallback(window, redisLatency);
        if ((redisLatency == null || redisLatency.getOrDefault("avg", 0.0) == 0.0)
                && latencyStats.getOrDefault("avg", 0.0) == 0.0) {
            SpanDerivedLatency sd = getTtftAndLatencyFromSpans();
            if (sd.e2eValid) {
                latencyStats = Map.of("avg", sd.e2eAvg, "p50", sd.e2eP50, "p95", sd.e2eP95, "p99", sd.e2eP99);
            }
        }
        return latencyStats.getOrDefault("p95", 0.0);
    }

    /**
     * 获取历史指标（H2 温层）
     */
    List<MetricsAgg> getHistory(Instant from, Instant to, String step) {
        if (from == null) from = Instant.now().minusSeconds(3600);
        if (to == null) to = Instant.now();
        if (step == null || step.isBlank()) step = "5m";

        return metricsAggRepository.findByAggWindowAndTimestampBetween(step, from, to);
    }

    @Autowired private ScopedAuxiliaryMetrics scopedAuxiliaryMetrics;
    public List<MetricsAgg> getHistory(Instant from,Instant to,String step,com.observability.security.SystemQueryScope scope) {
        return getHistoryResult(from,to,step,scope).data();
    }
    public record HistoryResult(List<MetricsAgg> data,Map<String,String> sourceStates,
                                Map<String,Map<String,MetricDataStatus>> systemSourceStates) { }
    public HistoryResult getHistoryResult(Instant from,Instant to,String step,com.observability.security.SystemQueryScope scope) {
        if(from==null) from=Instant.now().minusSeconds(3600);if(to==null) to=Instant.now();
        if(step==null || step.isBlank()) step="5m";
        List<MetricsAgg> rows=new ArrayList<>();
        Map<String,String> states=new LinkedHashMap<>();Map<String,Map<String,MetricDataStatus>> systemStates=new LinkedHashMap<>();
        for(var entry:metricCatalog.listCatalog()) {
            var result=scopedAuxiliaryMetrics.query(entry.metricId(),from,to,step,scope);
            rows.addAll(scopedAuxiliaryMetrics.rows(result));states.put(entry.metricId(),result.status().name());
            systemStates.put(entry.metricId(),result.sourceStates());
        }
        rows.sort(java.util.Comparator.comparing(MetricsAgg::getTimestamp)); return new HistoryResult(rows,states,systemStates);
    }
    public TrendVO getTrend(int hours,com.observability.security.SystemQueryScope scope) {
        return getTrendResult(hours,scope).data();
    }
    public static final int MAX_TREND_HOURS = 168;

    public record TrendResult(TrendVO data,Map<String,String> sourceStates,
                              Map<String,Map<String,MetricDataStatus>> systemSourceStates) { }
    public TrendResult getTrendResult(int hours,com.observability.security.SystemQueryScope scope) {
        if(scope==null || scope.readableSystemKeys().isEmpty()) throw new org.springframework.security.access.AccessDeniedException("NO_SYSTEM_SCOPE");
        if(hours<1 || hours>MAX_TREND_HOURS) throw new IllegalArgumentException("hours must be 1..168");
        Instant to=Instant.now(),from=to.minusSeconds(hours*3600L);int size=hours*2;
        long[] req=new long[size];Map<Integer,Map<String,long[]>> tokenGroups=new HashMap<>();
        var scopedSpans=spanRepository.findBySystemKeyInAndStartTimeBetweenOrderByStartTimeDesc(scope.readableSystemKeys(),from,to);
        for(var span:scopedSpans) if(span.getParentSpanId()==null || span.getParentSpanId().isBlank()) {
            int i=(int)((span.getStartTime().getEpochSecond()-from.getEpochSecond())/1800);if(i>=0 && i<size) req[i]++;
        }
        Map<String,String> states=new LinkedHashMap<>();Map<String,Map<String,MetricDataStatus>> systemStates=new LinkedHashMap<>();
        for(String id:List.of("RUN-011","RUN-012")) {
          var result=scopedAuxiliaryMetrics.query(id,from,to,"5m",scope);
          states.put(id,result.status().name());systemStates.put(id,result.sourceStates());
          for(var row:scopedAuxiliaryMetrics.rows(result)) {
            int i=(int)((row.getTimestamp().getEpochSecond()-from.getEpochSecond())/1800);
            if(i>=0 && i<size) {
                long[] group=tokenGroups.computeIfAbsent(i,k -> new HashMap<>()).computeIfAbsent(row.getSystemKey()+"/"+extractTagValue(row.getTags(),"model"),k -> new long[3]);
                int direction="RUN-011".equals(id)?0:1;group[direction]+=row.getValue().longValue();group[2]|=1L<<direction;
            }
        }
        }
        List<String> times=new ArrayList<>();List<Long> requests=new ArrayList<>(),tokens=new ArrayList<>();
        for(int i=0;i<size;i++) {
            times.add(java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.of("Asia/Shanghai")).format(from.plusSeconds(i*1800L)));
            requests.add(scopedSpans.isEmpty()?null:req[i]);
            var groups=tokenGroups.get(i);
            tokens.add(groups==null || groups.values().stream().anyMatch(v -> v[2]!=3)?null:
                    groups.values().stream().mapToLong(v -> v[0]+v[1]).sum());
        }
        return new TrendResult(new TrendVO(times,requests,tokens),states,systemStates);
    }

    /**
     * 获取指定指标名称的历史数据
     */
    List<MetricsAgg> getMetricHistory(String metricName, Instant from, Instant to) {
        if (from == null) from = Instant.now().minusSeconds(3600);
        if (to == null) to = Instant.now();
        return metricsAggRepository.findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metricName, from, to);
    }

    /**
     * 请求 & Token 趋势（最近 hours 小时，按 30 分钟分桶，共 hours*2 个桶）
     *
     * - 请求量：根 span（parentSpanId 为空）按时间分桶计数。
     *   （request_count 仅存 Redis，未落 H2，故趋势请求量改由根 span 推导，数据来自 H2 spans 表）
     * - Token：llm.token.input / llm.token.output 为累计 Counter，
     *   按桶计算「相邻 1m 累计值之差」作为该桶实际消耗量（处理 Core 重启归零：差值为负时把当前值当作增量）。
     */
    TrendVO getTrend(int hours) {
        int buckets = Math.max(1, hours * 2);          // 30min / 桶
        long bucketSec = 1800;
        Instant to = Instant.now();
        Instant from = to.minusSeconds((long) hours * 3600);
        long fromSec = from.getEpochSecond();

        // ── 请求量：根 span 计数 ──
        long[] req = new long[buckets];
        try {
            List<Instant> rootTimes = spanRepository.findRootSpanStartTimesSince(from);
            for (Instant t : rootTimes) {
                int idx = (int) ((t.getEpochSecond() - fromSec) / bucketSec);
                if (idx >= 0 && idx < buckets) req[idx]++;
            }
        } catch (Exception e) {
            log.debug("[MetricsQuery] trend root span count failed errorType={}",
                    e.getClass().getSimpleName());
        }

        // ── Token：累计增量 ──
        long[] tok = new long[buckets];
        addTokenDeltaByBucket(tok, "llm.token.input", from, to, fromSec, bucketSec);
        addTokenDeltaByBucket(tok, "llm.token.output", from, to, fromSec, bucketSec);

        // ── 时间标签（HH:mm）──
        List<String> times = new java.util.ArrayList<>();
        java.time.ZoneId zone = java.time.ZoneId.of("Asia/Shanghai");
        for (int i = 0; i < buckets; i++) {
            java.time.LocalDateTime b = java.time.LocalDateTime.ofInstant(from.plusSeconds((long) i * bucketSec), zone);
            times.add(String.format("%02d:%02d", b.getHour(), b.getMinute()));
        }

        List<Long> requests = new java.util.ArrayList<>();
        for (long v : req) requests.add(v);
        List<Long> tokens = new java.util.ArrayList<>();
        for (long v : tok) tokens.add(v);

        return new TrendVO(times, requests, tokens);
    }

    /** 将累计 Counter 按桶拆成增量并累加（处理计数器重启归零） */
    private void addTokenDeltaByBucket(long[] buckets, String metric, Instant from, Instant to,
                                       long fromSec, long bucketSec) {
        try {
            List<MetricsAgg> list = metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metric, from, to);
            Double prev = null;
            for (MetricsAgg m : list) {
                double v = m.getValue() != null ? m.getValue() : 0.0;
                if (prev != null) {
                    double delta = v - prev;
                    int idx = (int) ((m.getTimestamp().getEpochSecond() - fromSec) / bucketSec);
                    if (idx >= 0 && idx < buckets.length) {
                        if (delta > 0 && delta <= v) {
                            buckets[idx] += (long) delta;            // 正常增量
                        } else if (delta < 0) {
                            buckets[idx] += (long) v;                // 重启归零：当前累计值即本桶增量
                        }
                    }
                }
                prev = v;
            }
        } catch (Exception e) {
            log.debug("[MetricsQuery] trend token delta failed metric={} errorType={}",
                    metric, e.getClass().getSimpleName());
        }
    }

    // ==================== H2 回退聚合工具（严格使用索引查询） ====================

    /** 按精确 metricName 查询，命中 idx_metrics_name_ts 索引 */
    private long sumMetricValue(String metricName, Instant from, Instant to) {
        try {
            return metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metricName, from, to)
                    .stream()
                    .mapToLong(m -> m.getValue() != null ? m.getValue().longValue() : 0L)
                    .sum();
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 fallback sum failed metric={} errorType={}",
                    metricName, e.getClass().getSimpleName());
            return 0L;
        }
    }

    /** Get the max metric value over the window - for cumulative counters.
     *  Core 重启会使 cumulative 计数器归零，故取窗口内 MAX（=真实累计总量），
     *  而非最后一行（最后一行可能只是重启后的小计）。 */
    private long getMaxMetricValue(String metricName, Instant from, Instant to) {
        try {
            var list = metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc(metricName, from, to);
            if (list.isEmpty()) return 0L;
            long max = 0L;
            for (var m : list) {
                if (m.getValue() != null) {
                    long v = m.getValue().longValue();
                    if (v > max) max = v;
                }
            }
            return max;
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 max value failed metric={} errorType={}",
                    metricName, e.getClass().getSimpleName());
            return 0L;
        }
    }


    private Map<String, Long> aggregateIntentDistribution(Instant from, Instant to) {
        Map<String, Long> result = new HashMap<>();
        // 只查 router.decision.outcome 的 dataPoints（含 domain tag），不扫全表
        try {
            List<MetricsAgg> list = metricsAggRepository
                    .findByMetricNameAndTimestampBetweenOrderByTimestampAsc("agent.router.decision.outcome", from, to);
            for (MetricsAgg m : list) {
                String domain = extractTagValue(m.getTags(), "domain");
                if (domain != null && !domain.isBlank()) {
                    result.merge(domain, m.getValue() != null ? m.getValue().longValue() : 0L, Long::sum);
                }
            }
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 intent fallback failed errorType={}",
                    e.getClass().getSimpleName());
        }
        return result;
    }

    private String extractTagValue(String tagsJson, String key) {
        if (tagsJson == null || tagsJson.isBlank()) return null;
        try {
            Map<String, String> tags = objectMapper.readValue(tagsJson, new TypeReference<Map<String, String>>() {});
            return tags.get(key);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== Redis-first H2-fallback helpers ====================
    //
    // Semantics:
    //   Counter metrics (request_count, token_*, agent_call, etc.):
    //     H2 snapshot stores the latest cumulative value. Fallback is semantically correct.
    //
    //   Gauge metrics (dau, accuracy, conversion, etc.):
    //     H2 snapshot stores the latest instantaneous value. Fallback represents
    //     'last known good value' (at most 30s stale).
    //
    //   ZSET distribution metrics (latency P50/P95, TTFT P50/P95/P99):
    //     H2 snapshot stores pre-computed percentile values, NOT the raw distribution.
    //     Fallback returns 'last computed percentiles' which may not reflect the current
    //     request window. This is acceptable for dashboard continuity during Redis outages.
    //
    //   HASH distribution (intent_distribution):
    //     H2 snapshot stores per-intent counts at snapshot time. Fallback returns the
    //     latest snapshot which is a point-in-time count, not a live cumulative total.
    //
    //   Derived metrics (error_rate, qps) are NOT snapshotted - they are always
    //   computed from the (possibly fallback) raw counters.

    /**
     * 基于 H2 spans 真实统计 Agent 分层调用数（L0/L1/L2，按 agent 视角每请求计 1 次）。
     * <p>
     * 旧实现用 Redis 计数器按 OTLP 指标导出次数累加（incrementAgentRedis），因指标是累积计数器、
     * 按 scrape 周期反复导出，计数被放大 N 倍且 L1 匹配名集更宽导致 L1 反超 L0（第十五轮诊断）。
     * 改为 COUNT(DISTINCT trace_id)：operation_name 前缀 'L0:%' / 'L1%' / 'L2:%'，
     * 使每个请求（每 trace）在 L1/L2 只计 1 次，即使该层内部展开多个 LLM 子 span（L1-LLM1/L1-LLM2、
     * L2 多 step）也只算 1 个 agent —— 符合第十八轮用户决策「agent 统计依然是 1」。
     * 结果天然 L0 ≥ L1 ≥ L2（正常流每请求各 1 次；仅工作流请求才有 L2，故 L2 ≤ L1 = L0）。
     * 60s 节流缓存，避免每次 3s 轮询都做全表 COUNT。
     */
    private long[] getAgentCallCountsFromSpans() {
        long now = System.currentTimeMillis();
        if (now - lastAgentCallMs < 60_000) {
            return new long[]{cachedL0, cachedL1, cachedL2};
        }
        lastAgentCallMs = now;
        try {
            Instant from = Instant.now().minusSeconds(2 * 86400L); // 最近 2d，与 H2 保留期一致
            long l0 = spanRepository.countDistinctTraceByOpNamePrefixSince("L0:%", from);
            // L1 层有三种 span 名：L1:（ChatService 纯 CHAT 直答）、L1-LLM1:（ContextRouter）、
            // L1-LLM2:（SubGraphRouter）。用 'L1%' 匹配全部三种，再按 trace DISTINCT 去重=每请求计 1 次。
            // 切勿用 'L1:%'——那样只会匹配到极少数纯 CHAT 的 L1: span，漏掉几乎每请求都有的 L1-LLM1/L1-LLM2。
            long l1 = spanRepository.countDistinctTraceByOpNamePrefixSince("L1%", from);
            long l2 = spanRepository.countDistinctTraceByOpNamePrefixSince("L2:%", from);
            cachedL0 = l0; cachedL1 = l1; cachedL2 = l2;
            return new long[]{l0, l1, l2};
        } catch (Exception e) {
            log.debug("[MetricsQuery] agent call count from spans failed errorType={}",
                    e.getClass().getSimpleName());
            return new long[]{cachedL0, cachedL1, cachedL2};
        }
    }

    private long getLongWithFallback(String redisKey, long redisValue) {
        if (redisValue > 0) return redisValue;
        try {
            return snapshotRepository.findLatestValueByKey(redisKey)
                    .map(v -> v.longValue())
                    .filter(v -> v > 0)
                    .orElse(0L);
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 snapshot fallback failed key={} errorType={}",
                    redisKey, e.getClass().getSimpleName());
            return 0L;
        }
    }


    private Map<String, Long> getIntentDistributionWithFallback(Map<String, Long> redisValue) {
        if (redisValue != null && !redisValue.isEmpty()) return redisValue;
        try {
            var snapshots = snapshotRepository.findByMetricKeyStartingWithOrderByTimestampDesc("intent_distribution:");
            Map<String, Long> result = new HashMap<>();
            for (var s : snapshots) {
                String intent = s.getMetricKey().substring("intent_distribution:".length());
                if (!result.containsKey(intent) && s.getMetricValue() != null && s.getMetricValue() > 0) {
                    result.put(intent, s.getMetricValue().longValue());
                }
            }
            return result;
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 intent distribution fallback failed errorType={}",
                    e.getClass().getSimpleName());
            return Map.of();
        }
    }

    private Map<String, Double> getLatencyStatsWithFallback(String window, Map<String, Double> redisValue) {
        if (redisValue != null && (redisValue.getOrDefault("avg", 0.0) > 0 || redisValue.getOrDefault("p50", 0.0) > 0)) {
            return redisValue;
        }
        try {
            double avg = snapshotRepository.findLatestValueByKey("latency_avg:" + window).orElse(0.0);
            double p50 = snapshotRepository.findLatestValueByKey("latency_p50:" + window).orElse(0.0);
            double p95 = snapshotRepository.findLatestValueByKey("latency_p95:" + window).orElse(0.0);
            double p99 = snapshotRepository.findLatestValueByKey("latency_p99:" + window).orElse(0.0);
            // 护栏：H2 快照中的 avg/p50/p95/p99 任一超过 SANE_SPAN_CEILING_MS，视为陈旧垃圾值
            // （如某次泄漏 span 主导了历史聚合），按 0 处理，使调用方回退到已加护栏的 spanDerived 路径。
            long ceiling = SpanDurationNormalizer.SANE_SPAN_CEILING_MS;
            if (avg > ceiling || p50 > ceiling || p95 > ceiling || p99 > ceiling) {
                log.debug("[MetricsQuery] H2 latency snapshot for window={} exceeds sane ceiling ({}ms); "
                        + "treating as stale garbage and falling back to span-derived stats", window, ceiling);
                return Map.of("avg", 0.0, "p50", 0.0, "p95", 0.0, "p99", 0.0);
            }
            return Map.of("avg", avg, "p50", p50, "p95", p95, "p99", p99);
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 latency fallback failed errorType={}",
                    e.getClass().getSimpleName());
            return Map.of("avg", 0.0, "p50", 0.0, "p95", 0.0, "p99", 0.0);
        }
    }

    private Map<String, Long> getTTFTStatsWithFallback(String window, Map<String, Long> redisValue) {
        if (redisValue != null && (redisValue.getOrDefault("p50", 0L) > 0 || redisValue.getOrDefault("p95", 0L) > 0)) {
            return redisValue;
        }
        try {
            long p50 = snapshotRepository.findLatestValueByKey("ttft_p50:" + window).map(v -> v.longValue()).orElse(0L);
            long p95 = snapshotRepository.findLatestValueByKey("ttft_p95:" + window).map(v -> v.longValue()).orElse(0L);
            long p99 = snapshotRepository.findLatestValueByKey("ttft_p99:" + window).map(v -> v.longValue()).orElse(0L);
            return Map.of("p50", p50, "p95", p95, "p99", p99);
        } catch (Exception e) {
            log.debug("[MetricsQuery] H2 TTFT fallback failed errorType={}",
                    e.getClass().getSimpleName());
            return Map.of("p50", 0L, "p95", 0L, "p99", 0L);
        }
    }

    /**
     * 基于 H2 的真实错误率 = 错误数 / 时间范围内操作总数（6h 窗口），结果恒为 0~1 分数。
     * 错误数优先取 spans 中 statusCode='ERROR' 的计数；若 Core 优雅处理异常未标记 ERROR 状态，
     * 则回退到权威错误计数器 llm.error.count（OTel 累计值，窗口内取 MAX），避免错误率恒为 0。
     * 与 Redis 计数器（按指标「导出次数」累加，比例严重失真，曾达 366%）彻底解耦。
     * 带 60s 缓存，避免每次 3s 轮询都做全表 COUNT。
     */
    private double getErrorRateFromSpans() {
        long now = System.currentTimeMillis();
        if (now - lastErrorRateMs < 60_000) {
            return cachedErrorRate;
        }
        lastErrorRateMs = now;
        try {
            Instant to = Instant.now();
            Instant from = to.minusSeconds(6 * 3600L);
            long total = spanRepository.countByTimeRange(from, to);
            if (total <= 0) {
                cachedErrorRate = 0.0;
                return 0.0;
            }
            long errorSpans = spanRepository.countErrorsByTimeRange(from, to);
            long llmErr = getMaxMetricValue("llm.error.count", from, to);
            long errors = Math.max(errorSpans, llmErr);
            double rate = (double) errors / total;
            if (rate < 0) rate = 0.0;
            if (rate > 1) rate = 1.0;
            cachedErrorRate = rate;
            return rate;
        } catch (Exception e) {
            log.debug("[MetricsQuery] span-based error rate failed errorType={}",
                    e.getClass().getSimpleName());
            return cachedErrorRate;
        }
    }

    // ==================== H2 spans 推导 TTFT / E2E 时延兜底 ====================
    //
    // 根因（Bug 2）：实时 P95 完全依赖 Core 上报的 OTel 直方图（OtlpParserService
    //   setLatencyPercentiles / setTTFTPercentiles 写入 Redis latency:stats:* /
    //   ttft:stats:*）。当 Core 未运行或无实时流量时，Redis 哈希缺失，H2 快照表也未
    //   写入对应键，getTTFTStatsWithFallback / getLatencyStatsWithFallback 只能返 0，
    //   导致总览大屏「首 Token 时延 P95」「P95 系统时延」恒为 0ms。
    //
    // 修复：此处基于 H2 spans 真实重算（复用 TraceQueryService.computeTTFT 成熟算法 +
    //   SpanDurationNormalizer 校正畸大时长），作为缺数据时的兜底，使大屏显示真实历史值
    //   而非 0。仍保留 Redis 实时值的优先级（实时流量下以 OTel 直方图为准）。
    //   带 60s 节流，避免 3s 轮询频繁全表扫描。

    /**
     * 基于 H2 spans 真实推导 TTFT 与 E2E（系统时延）百分位。
     * 取最近 2d 去重 trace，逐 trace 加载 span → 归一化畸大时长 →
     * 用 computeTTFT 计算 TTFT、用根 span durationMs 计算 E2E，聚合 P50/P95/P99。
     * 60s 节流缓存（无论是否有效均缓存，避免无数据时每 3s 全表扫描）。
     */
    private SpanDerivedLatency getTtftAndLatencyFromSpans() {
        long now = System.currentTimeMillis();
        if (now - lastSpanLatencyMs < 60_000) {
            return new SpanDerivedLatency(cachedTtftP50, cachedTtftP95, cachedTtftP99, cachedTtftValid,
                    cachedE2eAvg, cachedE2eP50, cachedE2eP95, cachedE2eP99, cachedE2eValid);
        }
        lastSpanLatencyMs = now;
        try {
            Instant from = Instant.now().minusSeconds(2 * 86400L); // 最近 2d，与 H2 保留期一致
            List<String> traceIds = spanRepository.findDistinctTraceIdsSince(from);
            List<Long> ttftVals = new ArrayList<>();
            List<Long> e2eVals = new ArrayList<>();
            for (String traceId : traceIds) {
                List<SpanEntity> spans = spanRepository.findByTraceIdOrderByStartTimeAsc(traceId);
                if (!ClockSkewMetricEligibility.isEligible(spans)) continue;
                // 校正偶发畸大 span 时长（Core OTel 曾上报 ~1000x 值），保证 E2E/TTFT 真实
                SpanDurationNormalizer.normalize(spans);
                Long ttft = traceQueryService.computeTTFT(spans);
                // 护栏：丢弃 > SANE_SPAN_CEILING_MS 的畸大值（如残留泄漏 span 导致 ~39 分钟墙钟跨度）。
                // 即使归一化漏网，P95/P99 也不会被单个 outlier 主导。
                if (ttft != null && ttft > 0 && ttft <= SpanDurationNormalizer.SANE_SPAN_CEILING_MS) {
                    ttftVals.add(ttft);
                }
                Long e2e = computeE2eDurationMs(spans);
                if (e2e != null && e2e > 0 && e2e <= SpanDurationNormalizer.SANE_SPAN_CEILING_MS) {
                    e2eVals.add(e2e);
                }
            }
            ttftVals.sort(Long::compareTo);
            e2eVals.sort(Long::compareTo);

            long t50 = percentileLong(ttftVals, 50);
            long t95 = percentileLong(ttftVals, 95);
            long t99 = percentileLong(ttftVals, 99);
            boolean tv = !ttftVals.isEmpty() && (t50 > 0 || t95 > 0);

            double eAvg = e2eVals.isEmpty() ? 0.0
                    : e2eVals.stream().mapToLong(Long::longValue).average().orElse(0.0);
            double e50 = percentileDouble(e2eVals, 50);
            double e95 = percentileDouble(e2eVals, 95);
            double e99 = percentileDouble(e2eVals, 99);
            boolean ev = !e2eVals.isEmpty() && (eAvg > 0 || e95 > 0);

            cachedTtftP50 = t50; cachedTtftP95 = t95; cachedTtftP99 = t99; cachedTtftValid = tv;
            cachedE2eAvg = eAvg; cachedE2eP50 = e50; cachedE2eP95 = e95; cachedE2eP99 = e99; cachedE2eValid = ev;
            return new SpanDerivedLatency(t50, t95, t99, tv, eAvg, e50, e95, e99, ev);
        } catch (Exception e) {
            log.debug("[MetricsQuery] span-based TTFT/latency fallback failed errorType={}",
                    e.getClass().getSimpleName());
            return new SpanDerivedLatency(cachedTtftP50, cachedTtftP95, cachedTtftP99, cachedTtftValid,
                    cachedE2eAvg, cachedE2eP50, cachedE2eP95, cachedE2eP99, cachedE2eValid);
        }
    }

    /**
     * E2E（系统时延）= 根 span（HTTP SERVER 入口 /api/bank/chat）归一化后的 durationMs；
     * 无明确根时回退到整条 trace 的墙钟跨度（max(end) - min(start)）。
     */
    private Long computeE2eDurationMs(List<SpanEntity> spans) {
        if (spans == null || spans.isEmpty()) return null;
        SpanEntity root = null;
        for (var s : spans) {
            if (s.getParentSpanId() == null || s.getParentSpanId().isEmpty()) {
                if ("SERVER".equals(s.getKind())
                        || (s.getOperationName() != null && s.getOperationName().contains("/api/bank/chat"))) {
                    root = s;
                    break;
                }
            }
        }
        if (root == null) root = spans.get(0);
        if (root.getDurationMs() != null && root.getDurationMs() > 0) return root.getDurationMs();
        long minStart = Long.MAX_VALUE, maxEnd = Long.MIN_VALUE;
        for (var s : spans) {
            if (s.getStartTime() != null) minStart = Math.min(minStart, s.getStartTime().toEpochMilli());
            if (s.getEndTime() != null) maxEnd = Math.max(maxEnd, s.getEndTime().toEpochMilli());
        }
        if (minStart != Long.MAX_VALUE && maxEnd != Long.MIN_VALUE && maxEnd >= minStart) {
            long wallClock = maxEnd - minStart;
            // 护栏：墙钟跨度超过 SANE_SPAN_CEILING_MS（10min）说明该 trace 含泄漏/畸大 span，
            // 归一化未能校正（无 CLIENT 子树包络）。返回 null 而非巨大值，避免污染 P95/E2E 统计。
            if (wallClock > SpanDurationNormalizer.SANE_SPAN_CEILING_MS) {
                return null;
            }
            return wallClock;
        }
        return null;
    }

    /** 升序长整型列表的分位数（线性插值） */
    private static long percentileLong(List<Long> sorted, double p) {
        if (sorted == null || sorted.isEmpty()) return 0L;
        if (sorted.size() == 1) return sorted.get(0);
        double rank = (p / 100.0) * (sorted.size() - 1);
        int lo = (int) Math.floor(rank);
        int hi = (int) Math.ceil(rank);
        if (lo == hi) return sorted.get(lo);
        double frac = rank - lo;
        long a = sorted.get(lo), b = sorted.get(hi);
        return Math.round(a + (b - a) * frac);
    }

    /** 升序长整型列表的分位数（线性插值，返回 double 用于 E2E 时延） */
    private static double percentileDouble(List<Long> sorted, double p) {
        if (sorted == null || sorted.isEmpty()) return 0.0;
        if (sorted.size() == 1) return sorted.get(0).doubleValue();
        double rank = (p / 100.0) * (sorted.size() - 1);
        int lo = (int) Math.floor(rank);
        int hi = (int) Math.ceil(rank);
        if (lo == hi) return sorted.get(lo).doubleValue();
        double frac = rank - lo;
        double a = sorted.get(lo).doubleValue(), b = sorted.get(hi).doubleValue();
        return a + (b - a) * frac;
    }

    /** H2 spans 推导结果的不可变载体 */
    private static final class SpanDerivedLatency {
        final long ttftP50, ttftP95, ttftP99;
        final boolean ttftValid;
        final double e2eAvg, e2eP50, e2eP95, e2eP99;
        final boolean e2eValid;

        SpanDerivedLatency(long ttftP50, long ttftP95, long ttftP99, boolean ttftValid,
                           double e2eAvg, double e2eP50, double e2eP95, double e2eP99, boolean e2eValid) {
            this.ttftP50 = ttftP50; this.ttftP95 = ttftP95; this.ttftP99 = ttftP99; this.ttftValid = ttftValid;
            this.e2eAvg = e2eAvg; this.e2eP50 = e2eP50; this.e2eP95 = e2eP95; this.e2eP99 = e2eP99; this.e2eValid = e2eValid;
        }

        public double getE2eP99() { return e2eP99; }
    }
}
