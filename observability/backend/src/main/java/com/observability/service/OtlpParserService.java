package com.observability.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.ApiResponse;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.ingest.IngestMaskingPolicy;
import com.observability.ingest.GraphIdentitySafety;
import com.observability.ingest.OpenJiuwenCompletionPolicy;
import com.observability.ingest.PythonReprParser;
import com.observability.ingest.SystemDirectory;
import com.observability.ingest.SystemResolution;
import com.observability.ingest.SystemResolver;
import com.observability.metrics.catalog.ResolvedMapping;
import com.observability.metrics.catalog.GovernedKeyGroups;
import com.observability.metrics.catalog.SemanticMappingProfile;
import com.observability.metrics.catalog.SemanticMappingRepository;
import com.observability.metrics.catalog.ValueFormat;
import com.observability.metrics.MetricRejectionLedger;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BoundedJsonAttributes;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricIngestException;
import com.observability.metrics.OnlineMetricLedger;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.LlmLifecycleProjection;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.RagHitRateProjection;
import com.observability.metrics.Wave5RawLifecycleProjection;
import com.observability.model.LogEntity;
import com.observability.model.MetricsAgg;
import com.observability.model.SpanEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import com.observability.process.ProcessEventValidator;
import com.observability.process.ReasoningFragmentEvidence;
import com.observability.process.ProcessVocabulary;
import com.observability.process.TraceProcessProperties;
import com.observability.process.ProcessDemoAdmission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.HashMap;

/**
 * OTLP JSON 解析�?�?解析 OTLP HTTP JSON �?分发�?Redis（热层）�?H2（温层）
 *
 * 职责:
 * - Metrics: 提取 histogram/sum/gauge dataPoints �?Redis 计数�?+ H2 INSERT
 * - Traces:  提取 spans �?H2 INSERT + Redis LPUSH recent trace
 * - Logs:    提取 logRecords �?H2 INSERT + Redis LPUSH recent log
 */
@Slf4j
@Service
public class OtlpParserService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.observability.ingest.BankInputExecutionIdentity executionIdentity;

    private final RedisMetricsService redisMetricsService;
    private final MetricsAggRepository metricsAggRepository;
    private final SpanRepository spanRepository;
    private final LogRepository logRepository;
    private final ObjectMapper objectMapper;
    private final MetricIngestPort metricIngestPort;
    private final BackendMetricCatalog metricCatalog;
    private final MetricCompatibilityGuard metricCompatibilityGuard;
    private final BoundedJsonAttributes boundedLogAttributes;
    private final boolean legacyDualWrite;
    private final SystemResolver systemResolver;
    private final SystemDirectory systemDirectory;
    private final SemanticMappingRepository mappingRepository;
    private final MetricRejectionLedger rejectionLedger;
    private final IngestMaskingPolicy maskingPolicy;

    @Value("${observability.ingest.fixed-batch-admission:false}")
    private boolean fixedAdmission;
    private final boolean partialFailureTolerant;

    /** 过程校验与首写元数据；测试/裁剪上下文未装配时保持旧行为。 */
    @Autowired(required = false)
    private ProcessEventValidator processEventValidator;

    /** 显式开关；未装配（单测/裁剪上下文）时按旧行为处理。 */
    @Autowired(required = false)
    private TraceProcessProperties traceProcessProperties;

    @Autowired(required = false)
    private ProcessDemoAdmission processDemoAdmission;

    @Autowired(required = false)
    @Qualifier("processRetentionClock")
    private Clock processRetentionClock;

    @Value("${observability.ingest.clock-skew.enabled:true}")
    private boolean clockSkewDetectionEnabled = true;

    @Value("${observability.ingest.clock-skew.parent-tolerance-ms:20}")
    private long clockSkewParentToleranceMs = 20L;

    @Value("${observability.ingest.span-source-v1-enabled:false}")
    private boolean spanSourceV1Enabled;

    public OtlpParserService(RedisMetricsService redisMetricsService,
                             MetricsAggRepository metricsAggRepository,
                             SpanRepository spanRepository,
                             LogRepository logRepository,
                             ObjectMapper objectMapper,
                             MetricIngestPort metricIngestPort,
                             BackendMetricCatalog metricCatalog,
                             MetricCompatibilityGuard metricCompatibilityGuard,
                             @Value("${obs.ingest.legacy-dual-write:false}") boolean legacyDualWrite) {
        this(redisMetricsService, metricsAggRepository, spanRepository, logRepository, objectMapper,
                metricIngestPort, metricCatalog, metricCompatibilityGuard, legacyDualWrite,
                null, null, new SemanticMappingRepository(metricCatalog),
                MetricRejectionLedger.memoryOnly(), new IngestMaskingPolicy(), false);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OtlpParserService(RedisMetricsService redisMetricsService,
                             MetricsAggRepository metricsAggRepository,
                             SpanRepository spanRepository,
                             LogRepository logRepository,
                             ObjectMapper objectMapper,
                             MetricIngestPort metricIngestPort,
                             BackendMetricCatalog metricCatalog,
                             MetricCompatibilityGuard metricCompatibilityGuard,
                             @Value("${obs.ingest.legacy-dual-write:false}") boolean legacyDualWrite,
                             SystemResolver systemResolver,
                             SystemDirectory systemDirectory,
                             SemanticMappingRepository mappingRepository,
                             MetricRejectionLedger rejectionLedger,
                             IngestMaskingPolicy maskingPolicy,
                             @Value("${observability.ingest.partial-failure-tolerant:false}") boolean partialFailureTolerant) {
        this.redisMetricsService = redisMetricsService;
        this.metricsAggRepository = metricsAggRepository;
        this.spanRepository = spanRepository;
        this.logRepository = logRepository;
        this.objectMapper = objectMapper;
        this.metricIngestPort = metricIngestPort;
        this.metricCatalog = metricCatalog;
        this.metricCompatibilityGuard = metricCompatibilityGuard;
        this.boundedLogAttributes = new BoundedJsonAttributes(objectMapper);
        this.legacyDualWrite = legacyDualWrite;
        this.systemResolver = systemResolver;
        this.systemDirectory = systemDirectory;
        this.mappingRepository = mappingRepository;
        this.rejectionLedger = rejectionLedger;
        this.maskingPolicy = maskingPolicy;
        this.partialFailureTolerant = partialFailureTolerant;
    }

    // ==================== Metrics 解析 ====================

    /**
     * 解析 OTLP Metrics JSON �?Redis 热层 + H2 温层
     *
     * @return 成功解析�?dataPoint 数量
     */
    public int parseMetrics(OtlpMetricPayload payload) {
        return parseMetricsOutcome(payload).traversed();
    }

    /** Traversal is retained for compatibility; accepted is protocol consumption, not inserted facts. */
    public record MetricParseOutcome(int traversed, int protocolRejected) {
        public MetricParseOutcome {
            if (traversed < 0 || protocolRejected < 0 || protocolRejected > traversed)
                throw new IllegalArgumentException("INVALID_METRIC_PARSE_OUTCOME");
        }
        public int accepted() { return traversed - protocolRejected; }
    }

    private record AuthoritativeMetricOutcome(Set<Object> skipLegacy, int protocolRejected,
            Map<OtlpMetricPayload.ResourceMetric, String> owners) { }

    public MetricParseOutcome parseMetricsOutcome(OtlpMetricPayload payload) {
        if (payload == null || payload.getResourceMetrics() == null) {
            log.warn("[OtlpParser] Empty metrics payload");
            return new MetricParseOutcome(0, 0);
        }

        int parsed = countDataPoints(payload);
        if (parsed == 0) {
            return new MetricParseOutcome(0, 0);
        }
        String serviceName = payload.extractServiceName();
        Instant now = Instant.now();

        // Phase 1 is authoritative. A failure aborts before Redis/metrics_agg are touched,
        // allowing the Collector to retry and rely on MetricFact fingerprint idempotency.
        AuthoritativeMetricOutcome authoritative = ingestAuthoritativeMetrics(payload, now);
        var outcome = new MetricParseOutcome(parsed, authoritative.protocolRejected());

        // Phase 2 only preserves the old dashboard path. The durable claim prevents a
        // retried Collector export from incrementing legacy counters more than once.
        String batchFingerprint = metricBatchFingerprint(payload, authoritative);
        if (!legacyDualWrite) {
            log.info("[OtlpParser] Legacy Redis/metrics_agg dual-write disabled, service={}", serviceName);
            return outcome;
        }
        if (!metricCompatibilityGuard.claim(batchFingerprint, now)) {
            log.info("[OtlpParser] Skipped duplicate legacy metric batch, service={}", serviceName);
            return outcome;
        }
        applyLegacyMetricSideEffects(payload, now, authoritative.skipLegacy(), authoritative.owners());

        log.info("[OtlpParser] Parsed {} metric dataPoints, service={}", parsed, serviceName);
        return outcome;
    }

    private AuthoritativeMetricOutcome ingestAuthoritativeMetrics(OtlpMetricPayload payload, Instant now) {
        Set<Object> rejected = Collections.newSetFromMap(new IdentityHashMap<>());
        // Resolve once per resource. Legacy projection must neither re-count a rejection
        // nor switch owners if the directory changes between the two writes.
        Map<OtlpMetricPayload.ResourceMetric, String> owners = new IdentityHashMap<>();
        int protocolRejected = 0;
        for (var resourceMetric : payload.getResourceMetrics()) {
            if (resourceMetric.getScopeMetrics() == null) continue;
            SystemResolution resolution = resolutionFor(
                    resourceMetric.getResource() == null ? null : resourceMetric.getResource().getServiceName(),
                    resourceMetric.getResource() == null ? Map.of() : resourceMetric.getResource().attributeMap());
            if (!resolution.matched()) continue;
            String systemKey = resolution.systemKey();
            owners.put(resourceMetric, systemKey);
            for (var scopeMetric : resourceMetric.getScopeMetrics()) {
                if (scopeMetric.getMetrics() == null) continue;
                for (var metric : scopeMetric.getMetrics()) {
                    String metricName = metric.getName();
                    if (metric.getHistogram() != null && metric.getHistogram().getDataPoints() != null) {
                        for (var dp : metric.getHistogram().getDataPoints()) {
                            try {
                                requireSafeMetricFields(metric, dp.getAttributes());
                                requireSupportedSourceIdentity(resourceMetric, scopeMetric, dp.getAttributes());
                                double count = parseCount(dp.getCount());
                                if (fixedAdmission) validateDistribution(dp, count);
                                if (count == 0d) {
                                    // Micrometer emits an empty DELTA histogram every export step when
                                    // no new Timer sample was recorded. It carries no observation and
                                    // must not refresh the governed metric's data freshness.
                                    rejected.add(dp);
                                    continue;
                                }
                                if (count < 0d) {
                                    throw new IllegalArgumentException("Histogram count cannot be negative");
                                }
                                double average = count > 0 ? dp.getSum() / count : 0;
                                if (RagHitRateProjection.isRawMetric(metricName)) {
                                    ingestRawRagHitRate(
                                            dp.getAttributes(),
                                            dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                            average, count, dp.getSum(),
                                            dp.getBucketCounts(), dp.getExplicitBounds(),
                                            MetricAggregationTemporality.fromOtlp(
                                                    metric.getHistogram().getAggregationTemporality(),
                                                    MetricInstrument.DISTRIBUTION_SUMMARY),
                                            now, systemKey, sourceSeriesKey(resourceMetric, scopeMetric, metric, dp.getAttributes()));
                                    continue;
                                }
                                ingestGovernedMetric(
                                        metricName, metric.getUnit(), dp.getAttributes(),
                                        dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                        average, count, dp.getSum(),
                                        histogramPercentile(dp, 0.50),
                                        histogramPercentile(dp, 0.95),
                                        histogramPercentile(dp, 0.99),
                                        dp.getBucketCounts(), dp.getExplicitBounds(),
                                        MetricInstrument.TIMER,
                                        MetricAggregationTemporality.fromOtlp(
                                                metric.getHistogram().getAggregationTemporality(),
                                                MetricInstrument.TIMER),
                                        false,
                                        now, systemKey, sourceSeriesKey(resourceMetric, scopeMetric, metric, dp.getAttributes()), nativeToolSource(resourceMetric, scopeMetric));
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                protocolRejected++;
                                rejectGovernedPoint(rejected, dp, dp.getAttributes(), systemKey, metricName, rejectedPoint);
                            }
                        }
                    }
                    if (metric.getSum() != null && metric.getSum().getDataPoints() != null) {
                        for (var dp : metric.getSum().getDataPoints()) {
                            try {
                                requireSafeMetricFields(metric, dp.getAttributes());
                                requireSupportedSourceIdentity(resourceMetric, scopeMetric, dp.getAttributes());
                                ingestGovernedMetric(
                                        metricName, metric.getUnit(), dp.getAttributes(),
                                        dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                        nativeCounterValue(metricName, dp, systemKey), null, null, null, null, null,
                                        List.of(), List.of(), MetricInstrument.COUNTER,
                                        MetricAggregationTemporality.fromOtlp(
                                                metric.getSum().getAggregationTemporality(),
                                                MetricInstrument.COUNTER),
                                        metric.getSum().isMonotonic(),
                                        now, systemKey, sourceSeriesKey(resourceMetric, scopeMetric, metric, dp.getAttributes()), nativeToolSource(resourceMetric, scopeMetric));
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                protocolRejected++;
                                rejectGovernedPoint(rejected, dp, dp.getAttributes(), systemKey, metricName, rejectedPoint);
                            }
                        }
                    }
                    if (metric.getGauge() != null && metric.getGauge().getDataPoints() != null) {
                        for (var dp : metric.getGauge().getDataPoints()) {
                            try {
                                requireSafeMetricFields(metric, dp.getAttributes());
                                requireSupportedSourceIdentity(resourceMetric, scopeMetric, dp.getAttributes());
                                ingestGovernedMetric(
                                        metricName, metric.getUnit(), dp.getAttributes(),
                                        dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                        dp.requireOtlpNumberValue(), null, null, null, null, null,
                                        List.of(), List.of(), MetricInstrument.GAUGE,
                                        MetricAggregationTemporality.GAUGE, false, now, systemKey,
                                        sourceSeriesKey(resourceMetric, scopeMetric, metric, dp.getAttributes()), nativeToolSource(resourceMetric, scopeMetric));
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                protocolRejected++;
                                rejectGovernedPoint(rejected, dp, dp.getAttributes(), systemKey, metricName, rejectedPoint);
                            }
                        }
                    }
                }
            }
        }
        return new AuthoritativeMetricOutcome(rejected, protocolRejected, owners);
    }

    private void applyLegacyMetricSideEffects(
            OtlpMetricPayload payload, Instant now, Set<Object> rejectedGovernedPoints,
            Map<OtlpMetricPayload.ResourceMetric, String> owners) {
        for (var resourceMetric : payload.getResourceMetrics()) {
            if (resourceMetric.getScopeMetrics() == null) continue;
            String systemKey = owners.get(resourceMetric);
            if (systemKey == null) continue;
            for (var scopeMetric : resourceMetric.getScopeMetrics()) {
                if (scopeMetric.getMetrics() == null) continue;
                for (var metric : scopeMetric.getMetrics()) {
                    String metricName = metric.getName();
                    if (metric.getHistogram() != null && metric.getHistogram().getDataPoints() != null) {
                        for (var dp : metric.getHistogram().getDataPoints()) {
                            if (rejectedGovernedPoints.contains(dp)) continue;
                            if (RagHitRateProjection.isRawMetric(metricName)) continue;
                            try {
                                String dpTags = extractDataPointTags(dp.getAttributes());
                                double count = parseCount(dp.getCount());
                                double average = count > 0 ? dp.getSum() / count : 0;
                                double unitScale = legacyUnitScale(metricName, metric.getUnit());
                                double valueMs = average * unitScale;
                                double p50 = histogramPercentile(dp, 0.50) * unitScale;
                                double p95 = histogramPercentile(dp, 0.95) * unitScale;
                                double p99 = histogramPercentile(dp, 0.99) * unitScale;
                                if (isLatencyMetric(metricName)) {
                                    redisMetricsService.setLatencyPercentiles("1m", p50, p95, valueMs);
                                    redisMetricsService.setLatencyPercentiles("5m", p50, p95, valueMs);
                                    redisMetricsService.setLatencyPercentiles("15m", p50, p95, valueMs);
                                }
                                if (metricName.contains("first_token") || metricName.contains("first.token")
                                        || metricName.contains("time_to_first_chunk") || metricName.contains("ttft")) {
                                    redisMetricsService.setTTFTPercentiles(p50, p95, p99);
                                }
                                saveMetric(systemKey, metricName, dpTags, valueMs, "1m", now);
                            } catch (Exception e) {
                                log.warn("[OtlpParser] Failed legacy histogram projection for metric={}, errorType={}",
                                        metricName, e.getClass().getSimpleName());
                            }
                        }
                    }
                    if (metric.getSum() != null && metric.getSum().getDataPoints() != null) {
                        for (var dp : metric.getSum().getDataPoints()) {
                            if (rejectedGovernedPoints.contains(dp)) continue;
                            try {
                                String dpTags = extractDataPointTags(dp.getAttributes());
                                double value = dp.requireOtlpNumberValue();
                                if (metricName.contains("request") || metricName.contains("intent.recognized")) {
                                    // 累积计数器 delta 感知：OTLP Sum（cumulative）每 ~60s 全量重发一次累计值，
                                    // 值未变也重发；旧逻辑逐 dataPoint INCR +1 会在无用户访问时按导出频率虚涨。
                                    applyCounterDelta(metric.getSum().getAggregationTemporality(),
                                            metricName, dpTags, value, true);
                                }
                                if (metricName.contains("error")) {
                                    applyCounterDelta(metric.getSum().getAggregationTemporality(),
                                            metricName, dpTags, value, false);
                                }
                                if (dpTags != null && (metricName.contains("intent")
                                        || metricName.contains("router") || metricName.contains("domain"))) {
                                    extractAndUpdateIntent(dpTags);
                                }
                                if (metricName.startsWith("llm.token.") || metricName.startsWith("agent.token.")) {
                                    String tokenType = metricName.contains("input") ? "input"
                                            : (metricName.contains("output") ? "output" : "unknown");
                                    if (!"unknown".equals(tokenType)) {
                                        redisMetricsService.incrTokenCountDelta(
                                                "1m", tokenType, (long) value, metricName);
                                        redisMetricsService.incrTokenCountDelta(
                                                "5m", tokenType, (long) value, metricName);
                                    }
                                }
                                saveMetric(systemKey, metricName, dpTags, value, "1m", now);
                            } catch (Exception e) {
                                log.warn("[OtlpParser] Failed legacy sum projection for metric={}, errorType={}",
                                        metricName, e.getClass().getSimpleName());
                            }
                        }
                    }
                    if (metric.getGauge() != null && metric.getGauge().getDataPoints() != null) {
                        for (var dp : metric.getGauge().getDataPoints()) {
                            if (rejectedGovernedPoints.contains(dp)) continue;
                            try {
                                String dpTags = extractDataPointTags(dp.getAttributes());
                                double value = dp.requireOtlpNumberValue();
                                if (metricName.contains("session") && metricName.contains("active")) {
                                    redisMetricsService.setActiveSessions((long) value);
                                }
                                saveMetric(systemKey, metricName, dpTags, value, "1m", now);
                            } catch (Exception e) {
                                log.warn("[OtlpParser] Failed legacy gauge projection for metric={}, errorType={}",
                                        metricName, e.getClass().getSimpleName());
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 计数器指标（request/error 类）按 aggregation temporality 正确累加：
     * - CUMULATIVE（OTel 默认）：值为自进程启动的累计值，每个导出周期全量重发（值不变也重发），
     *   必须按 delta 换算后累加，否则会按导出频率虚涨；
     * - DELTA：值本身即自上次导出以来的增量，直接按值累加。
     */
    private void applyCounterDelta(String temporality, String metricName, String dpTags,
                                   double value, boolean requestCounter) {
        MetricAggregationTemporality parsed;
        try {
            parsed = MetricAggregationTemporality.fromOtlp(temporality, MetricInstrument.COUNTER);
        } catch (RuntimeException e) {
            // temporality 缺失或无法识别时按 CUMULATIVE 处理：宁可少计也不虚涨
            parsed = MetricAggregationTemporality.CUMULATIVE;
        }
        String seriesKey = counterSeriesKey(metricName, dpTags);
        for (String window : List.of("1m", "5m", "15m", "6h")) {
            if (parsed == MetricAggregationTemporality.DELTA) {
                long amount = (long) value;
                if (requestCounter) {
                    redisMetricsService.incrRequestCountBy(window, amount);
                } else {
                    redisMetricsService.incrErrorCountBy(window, amount);
                }
            } else {
                if (requestCounter) {
                    redisMetricsService.incrRequestCountDelta(window, value, seriesKey);
                } else {
                    redisMetricsService.incrErrorCountDelta(window, value, seriesKey);
                }
            }
        }
    }

    /** 稳定序列标识：metricName + tags 摘要，用于隔离不同属性序列的累计值基线。 */
    private String counterSeriesKey(String metricName, String tags) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((metricName + "|" + (tags == null ? "" : tags))
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString((metricName + "|" + tags).hashCode());
        }
    }

    @Autowired(required = false)
    private OnlineMetricLedger online;
    @org.springframework.beans.factory.annotation.Value("#{environment.matchesProfiles('m3-dify | m3-dify-dual')}")
    private boolean m3Dify;
    @Autowired(required = false)
    private com.observability.metrics.OnlineSignalLedger signals;

    private void rejectGovernedPoint(
            Set<Object> rejected, Object dataPoint, List<OtlpMetricPayload.Attribute> attributes, String systemKey, String metricName, RuntimeException cause) {
        rejected.add(dataPoint);
        String safeName = IngestMaskingPolicy.wouldMaskText(metricName) ? "(restricted)" : metricName;
        String reason = reasonOf(cause);
        if (online != null && online.system().equals(systemKey) && !(cause instanceof OnlineMetricLedger.Refusal)
                && !(cause instanceof RestrictedMetricField)) {
            online.reject(attributeMap(attributes), reason);
        }
        rejectionLedger.record(systemKey, safeName, reason, null);
        // The exception text can embed an untrusted unit or attribute, even for a known metric.
        log.warn("[OtlpParser] Dropped governed metric point metric={}, reason={}, reasonType={}",
                safeName, reason, cause.getClass().getSimpleName());
    }

    private static void requireSafeMetricFields(OtlpMetricPayload.Metric metric,
                                                List<OtlpMetricPayload.Attribute> attributes) {
        if (IngestMaskingPolicy.wouldMaskText(metric.getName()) || IngestMaskingPolicy.wouldMaskText(metric.getUnit())) {
            throw new RestrictedMetricField();
        }
        if (attributes == null) return;
        for (var attribute : attributes) {
            if (attribute != null && (IngestMaskingPolicy.wouldMaskText(attribute.getKey())
                    || (attribute.getValue() != null && !attribute.getValue().hasUnsupportedIdentity()
                    && IngestMaskingPolicy.wouldMaskText(attribute.getValue().getStringValue())))) {
                throw new RestrictedMetricField();
            }
        }
    }

    private static final class RestrictedMetricField extends IllegalArgumentException {}

    static String reasonOf(RuntimeException cause) {
        if (cause instanceof OnlineMetricLedger.Refusal refusal) return refusal.getMessage();
        if (cause instanceof RestrictedMetricField) return "RESTRICTED_METRIC_FIELD";
        if (cause instanceof OtlpMetricPayload.InvalidNumber invalid) return invalid.reason();
        if (cause instanceof MetricObservation.CumulativeDecrease) return "CUMULATIVE_DECREASE";
        if (cause instanceof MetricObservation.Conflict) return "POINT_CONFLICT";
        if (Set.of("UNMAPPED","INVALID_HISTOGRAM_VALUE","INVALID_BUCKET_SHAPE","INVALID_BUCKET_COUNT",
                "INVALID_BUCKET_BOUND","COUNT_SAFE_INTEGER_REQUIRED").contains(String.valueOf(cause.getMessage())))
            return cause.getMessage();
        if (cause instanceof NegativeLatencyObservation) return "CLOCK_SKEW_NEGATIVE_DURATION";
        if (cause instanceof ObservationOnlySource) return "OBSERVATION_ONLY_SOURCE";
        if (cause instanceof UnsupportedSourceIdentity) return "UNSUPPORTED_SOURCE_IDENTITY";
        String message = cause.getMessage() == null ? "" : cause.getMessage();
        // A governed name alone is not a unique identity (e.g. tokens without input/output).
        // Keep catalog fallback for unique names, but account unresolved identities as UNMAPPED.
        if (message.contains("Metric identity is absent or ambiguous in catalog")) {
            return "UNMAPPED";
        }
        // Measured 1103: the java native-execution meter emits bank.jiuwen.tool.execution.count and
        // the platform refuses it while the producer is not a registered owner. That refusal used to
        // fall through to NAME_MISMATCH, which points the next reader at the metric name - the exact
        // wrong direction the note above warns about. The guard is governance, so say governance.
        if (message.contains("NATIVE_TOOL_SOURCE_OWNER_REQUIRED")) {
            return "TOOL_SOURCE_OWNER_REQUIRED";
        }
        if (message.contains("external or evaluation")) {
            return "NON_REALTIME_STATUS";
        }
        if (message.contains("instrument")) {
            return "INSTRUMENT_MISMATCH";
        }
        if (message.contains("fixed tag") || message.contains("Conflicting metric tag")) {
            return "FIXED_TAG_MISMATCH";
        }
        // 单位不符是独立故障面：目录单位（如 RUN-011 的 {token}）与数据点 unit 不可换算时，
        // 过去会落到下面的 NAME_MISMATCH 兜底，让排查一直盯着「指标名」，1030 因此多绕一轮。
        if (message.contains("source unit")) {
            return "UNIT_MISMATCH";
        }
        if (message.contains("canonical name") || message.contains("Unknown metric")) {
            return "NAME_MISMATCH";
        }
        // A guard that names its refusal in a stable token is already self-describing; folding it
        // into NAME_MISMATCH sends the reader after the metric name. Measured 1103: exactly that
        // happened with NATIVE_TOOL_SOURCE_OWNER_REQUIRED, and the next guard's answer
        // (NON_REALTIME_STATUS) was only visible because it had its own branch.
        if (message.matches("[A-Z][A-Z0-9_]{5,60}")) {
            return message;
        }
        return "NAME_MISMATCH";
    }

    private int countDataPoints(OtlpMetricPayload payload) {
        int count = 0;
        for (var resourceMetric : payload.getResourceMetrics()) {
            if (resourceMetric.getScopeMetrics() == null) continue;
            for (var scopeMetric : resourceMetric.getScopeMetrics()) {
                if (scopeMetric.getMetrics() == null) continue;
                for (var metric : scopeMetric.getMetrics()) {
                    if (metric.getHistogram() != null && metric.getHistogram().getDataPoints() != null) {
                        count += metric.getHistogram().getDataPoints().size();
                    }
                    if (metric.getSum() != null && metric.getSum().getDataPoints() != null) {
                        count += metric.getSum().getDataPoints().size();
                    }
                    if (metric.getGauge() != null && metric.getGauge().getDataPoints() != null) {
                        count += metric.getGauge().getDataPoints().size();
                    }
                }
            }
        }
        return count;
    }

    private String metricBatchFingerprint(OtlpMetricPayload payload, AuthoritativeMetricOutcome outcome) {
        try {
            byte[] canonicalPayload = objectMapper.writeValueAsBytes(payload);
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(canonicalPayload);
            if (outcome.protocolRejected() > 0) {
                // A rejected numeric value may have the same legacy projection as its later correction.
                // Keep every valid historical batch fingerprint unchanged; domain-separate partial batches.
                List<Boolean> suppressed = new ArrayList<>();
                for (var resource : payload.getResourceMetrics()) {
                    if (resource.getScopeMetrics() == null) continue;
                    for (var scope : resource.getScopeMetrics()) {
                        if (scope.getMetrics() == null) continue;
                        for (var metric : scope.getMetrics()) {
                            if (metric.getHistogram() != null && metric.getHistogram().getDataPoints() != null)
                                metric.getHistogram().getDataPoints().forEach(point -> suppressed.add(outcome.skipLegacy().contains(point)));
                            if (metric.getSum() != null && metric.getSum().getDataPoints() != null)
                                metric.getSum().getDataPoints().forEach(point -> suppressed.add(outcome.skipLegacy().contains(point)));
                            if (metric.getGauge() != null && metric.getGauge().getDataPoints() != null)
                                metric.getGauge().getDataPoints().forEach(point -> suppressed.add(outcome.skipLegacy().contains(point)));
                        }
                    }
                }
                digest.update(objectMapper.writeValueAsBytes(List.of("legacy-partial-v1", suppressed)));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new MetricIngestException("Metric export batch fingerprint failed", e);
        }
    }

    private String sourceSeriesKey(OtlpMetricPayload.ResourceMetric resource,
                                   OtlpMetricPayload.ScopeMetric scope,
                                   OtlpMetricPayload.Metric metric,
                                   List<OtlpMetricPayload.Attribute> attributes) {
        try {
            var identity = sortedSourceAttributes(resource.getResource() == null ? null : resource.getResource().getAttributes());
            if (fixedAdmission) {
                // Only for the isolated demo route. Match resource/environment insert semantics on direct OTLP.
                Map.of("deployment.environment.name", "demo", "service.version", "1.0.0").forEach((key, text) -> {
                    var value = new OtlpMetricPayload.Value();
                    value.setStringValue(text);
                    identity.putIfAbsent(key, value);
                });
            }
            var material = java.util.Arrays.asList(
                    "otlp-source-series-v1", identity,
                    scope.getScope() == null ? null : scopeIdentity(scope.getScope().getName()),
                    scope.getScope() == null ? null : scopeIdentity(scope.getScope().getVersion()),
                    metric.getName(), metric.getUnit(), sortedSourceAttributes(attributes));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsBytes(material)));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new MetricIngestException("Metric source series identity failed", e);
        }
    }

    private String scopeIdentity(String field) {
        // Proto3 scalar defaults become empty strings. The Collector JSON writer omits them.
        return fixedAdmission && "".equals(field) ? null : field;
    }

    private static void requireSupportedSourceIdentity(OtlpMetricPayload.ResourceMetric resource,
                                                       OtlpMetricPayload.ScopeMetric scope,
                                                       List<OtlpMetricPayload.Attribute> attributes) {
        if (resource.getResource() != null) {
            if (resource.getResource().getDroppedAttributesCount() != 0) throw new UnsupportedSourceIdentity();
            requireSupportedAttributes(resource.getResource().getAttributes());
        }
        if (scope.getScope() != null && (scope.getScope().getDroppedAttributesCount() != 0
                || (scope.getScope().getAttributes() != null && !scope.getScope().getAttributes().isEmpty()))) {
            throw new UnsupportedSourceIdentity();
        }
        requireSupportedAttributes(attributes);
    }

    private static void requireSupportedAttributes(List<OtlpMetricPayload.Attribute> attributes) {
        if (attributes == null) return;
        Set<String> keys = new java.util.HashSet<>();
        for (var attribute : attributes) {
            if (attribute == null || attribute.getKey() == null || attribute.getKey().isEmpty()
                    || !keys.add(attribute.getKey()) || attribute.getValue() == null
                    || attribute.getValue().hasUnsupportedIdentity()) throw new UnsupportedSourceIdentity();
        }
    }

    private static final class UnsupportedSourceIdentity extends IllegalArgumentException {
        private UnsupportedSourceIdentity() { super("Unsupported source identity"); }
    }

    private static Map<String, OtlpMetricPayload.Value> sortedSourceAttributes(List<OtlpMetricPayload.Attribute> attributes) {
        var sorted = new java.util.TreeMap<String, OtlpMetricPayload.Value>();
        if (attributes != null) for (var attribute : attributes) {
            if (attribute != null && attribute.getKey() != null) sorted.put(attribute.getKey(), attribute.getValue());
        }
        return sorted;
    }

    // ==================== Traces 解析 ====================

    /**
     * 解析 OTLP Traces JSON �?H2 温层 + Redis recent list
     *
     * @return 成功解析�?span 数量
     */
    public int parseTraces(OtlpTracePayload payload) {
        return parseTracesOutcome(payload).parsed();
    }

    public ParseOutcome parseTracesOutcome(OtlpTracePayload payload) {return parseTracesOutcome(payload,null);}

    public ParseOutcome parseDiagnosticTraces(com.observability.ingest.NativeDiagnosticTraceBundle bundle){return parseTracesOutcome(bundle.payload(),bundle);}

    private ParseOutcome parseTracesOutcome(OtlpTracePayload payload,com.observability.ingest.NativeDiagnosticTraceBundle diagnostics) {
        if (payload == null || payload.getResourceSpans() == null) {
            log.warn("[OtlpParser] Empty traces payload");
            return new ParseOutcome(0, 0, false);
        }

        int parsed = 0;
        int saveFailures = 0;
        int nativeConflicts = 0;
        List<SpanEntity> all = new ArrayList<>();
        Map<SpanEntity, String> svcOf = new IdentityHashMap<>();
        int resourceOrdinal=-1;
        for (var resourceSpan : payload.getResourceSpans()) {
            resourceOrdinal++;
            if (resourceSpan.getScopeSpans() == null) continue;
            String serviceName = resourceSpan.getServiceName();
            Map<String, String> resourceAttributes = resourceSpan.getResource() == null
                    ? Map.of() : resourceSpan.getResource().attributeMap();
            SystemResolution resolution = resolutionFor(serviceName, resourceAttributes);
            if (!resolution.matched()) continue;
            String difyRegistration = difyNativeAdmission == null ? null
                    : difyNativeAdmission.registrationFor(resolution.systemKey(), serviceName);
            String processProducer = processEventValidator != null
                    && (traceProcessProperties == null || traceProcessProperties.isEnabled())
                    ? processProducer(resourceSpan.getResource(), resolution.systemKey()) : null;
            int scopeOrdinal=-1;
            for (var scopeSpan : resourceSpan.getScopeSpans()) {
                scopeOrdinal++;
                if (scopeSpan.getSpans() == null) continue;
                int spanOrdinal=-1;
                for (var span : scopeSpan.getSpans()) {
                    spanOrdinal++;
                    try {
                        var diagnostic = diagnostics==null?null:diagnostics.project(new com.observability.ingest.NativeDiagnosticTraceBundle.Ordinal(resourceOrdinal,scopeOrdinal,spanOrdinal),span,serviceName,resolution.systemKey(),scopeSpan.getScope());
                        var inputExecution=com.observability.ingest.BankInputExecutionIdentity.typedGroup(span.getAttributes());
                        if(inputExecution!=null) {
                            if(executionIdentity==null)throw new com.observability.ingest.BankInputExecutionIdentity.ScopeDenied();
                            executionIdentity.authorizeTyped(resourceSpan.getResource()==null?null:resourceSpan.getResource().getAttributes(),span.getAttributes(),true);
                        }
                        var storedSpan=span;
                        if(inputExecution!=null) {
                            storedSpan=objectMapper.convertValue(span,OtlpTracePayload.Span.class);
                            storedSpan.setAttributes(com.observability.ingest.BankInputExecutionIdentity.without(span.getAttributes()));
                        }
                        if(diagnostic!=null&&"SELECTED".equals(diagnostic.status())){
                            storedSpan=objectMapper.convertValue(storedSpan,OtlpTracePayload.Span.class);
                            if(storedSpan.getAttributes()!=null)storedSpan.setAttributes(storedSpan.getAttributes().stream().filter(a->a==null||a.getKey()==null||!com.observability.ingest.NativeDiagnosticShapeValidator.KEYS.contains(a.getKey())).toList());
                            for(var refusal:diagnostic.refused().entrySet())if(com.observability.ingest.NativeDiagnosticShapeValidator.KEYS.contains(refusal.getKey()))rejectionLedger.record(resolution.systemKey(),refusal.getKey(),refusal.getValue(),null);
                        }
                        SpanEntity entity = buildSpanEntity(storedSpan, serviceName, inputExecution==null?resolution.systemKey():com.observability.ingest.BankInputExecutionIdentity.SYSTEM,
                                processProducer, scopeSpan.getScope(), difyRegistration);
                        entity.setAttributes(com.observability.ingest.BankInputExecutionIdentity.attach(objectMapper,entity.getAttributes(),inputExecution,false));
                        if(diagnostic!=null&&"SELECTED".equals(diagnostic.status())&&diagnostics.live()){
                            var attributes=(com.fasterxml.jackson.databind.node.ObjectNode)objectMapper.readTree(entity.getAttributes());
                            diagnostic.diagnostics().forEach(attributes::put);entity.setAttributes(objectMapper.writeValueAsString(attributes));
                        }
                        all.add(entity);
                        svcOf.put(entity, serviceName);
                    } catch (Exception e) {
                        log.warn("[OtlpParser] Failed to build span traceId={}, spanId={}, errorType={}",
                                span.getTraceId(), span.getSpanId(), e.getClass().getSimpleName());
                    }
                }
            }
        }

        enforceProcessAdmission(all);
        Map<String, List<SpanEntity>> byTrace = new LinkedHashMap<>();
        for (SpanEntity e : all) {
            byTrace.computeIfAbsent(e.getTraceId(), k -> new ArrayList<>()).add(e);
        }
        for (var entry : byTrace.entrySet()) {
            List<SpanEntity> group = entry.getValue();
            recordClockSkew(group);
            SpanDurationNormalizer.normalize(group);
            java.util.Set<String> systems = new java.util.LinkedHashSet<>();
            for (SpanEntity e : inParentFirstOrder(group)) {
                if (e.getSystemKey() != null) {
                    systems.add(e.getSystemKey());
                }
                try {
                    boolean governed = signals != null && signals.applies(e.getSystemKey());
                    boolean nativeWriter = difyNativeAdmission != null && difyNativeAdmission.hasNativeCredential();
                    if (nativeWriter) {
                        var prior = spanRepository.findTop2ByTraceIdAndSpanId(e.getTraceId(), e.getSpanId());
                        if (!prior.isEmpty()) {
                            if (prior.size() != 1 || !sameNativeSpan(prior.get(0), e)) {
                                nativeConflicts++;
                                rejectionLedger.record(e.getSystemKey(), "dify-native", "DIFY_NATIVE_SPAN_CONFLICT", null);
                            }
                            continue;
                        }
                    } else if (!governed && spanAlreadyStored(e)) {
                        continue;
                    }
                    if(diagnostics!=null&&!diagnostics.live()){
                        var attributes=(com.fasterxml.jackson.databind.node.ObjectNode)objectMapper.readTree(e.getAttributes());
                        for(String key:com.observability.ingest.NativeDiagnosticShapeValidator.KEYS)if(attributes.remove(key)!=null)rejectionLedger.record(e.getSystemKey(),key,"NATIVE_DIAGNOSTIC_CONTEXT_EXPIRED",null);
                        e.setAttributes(objectMapper.writeValueAsString(attributes));
                    }
                    if (governed) {
                        if (!signals.span(e)) continue;
                    } else {
                        spanRepository.save(e);
                    }
                    parsed++;
                    pushRecentTrace(e.getTraceId(), svcOf.get(e), e.getOperationName());
                } catch (Exception ex) {
                    if (ex instanceof org.springframework.dao.DataIntegrityViolationException && concurrentSpanSaved(e)) {
                        log.debug("[OtlpParser] Duplicate span identity skipped traceId={}, spanId={}",
                                e.getTraceId(), e.getSpanId());
                        continue;
                    }
                    saveFailures++;
                    rejectionLedger.record(e.getSystemKey(), e.getOperationName(), "PERSIST_FAILED", ex);
                    log.warn("[OtlpParser] Failed to save span traceId={}, spanId={}, errorType={}",
                            e.getTraceId(), e.getSpanId(), ex.getClass().getSimpleName());
                }
            }
            if (entry.getKey() != null) {
                try {
                    systems.addAll(spanRepository.findDistinctSystemKeysByTraceId(entry.getKey()));
                } catch (RuntimeException ignored) {
                    // Query is optional when the repository double does not implement it.
                }
            }
            if (systems.size() > 1) {
                rejectionLedger.record(String.join(",", systems), entry.getKey(), "CROSS_SYSTEM_TRACE", null);
            }
        }

        log.info("[OtlpParser] Parsed {} spans", parsed);
        if (saveFailures > 0 && !partialFailureTolerant) {
            throw new IllegalStateException("Failed to persist " + saveFailures + " spans");
        }
        int failures = saveFailures + nativeConflicts;
        return new ParseOutcome(parsed, failures, failures > 0);
    }

    private boolean sameNativeSpan(SpanEntity saved, SpanEntity incoming)
            throws com.fasterxml.jackson.core.JsonProcessingException {
        return java.util.Objects.equals(saved.getDifyNativeRegistration(), incoming.getDifyNativeRegistration())
                && java.util.Objects.equals(saved.getSystemKey(), incoming.getSystemKey())
                && java.util.Objects.equals(saved.getServiceName(), incoming.getServiceName())
                && java.util.Objects.equals(saved.getParentSpanId(), incoming.getParentSpanId())
                && java.util.Objects.equals(saved.getOperationName(), incoming.getOperationName())
                && java.util.Objects.equals(saved.getKind(), incoming.getKind())
                && java.util.Objects.equals(saved.getStatusCode(), incoming.getStatusCode())
                && java.util.Objects.equals(saved.getStartTime(), incoming.getStartTime())
                && java.util.Objects.equals(saved.getEndTime(), incoming.getEndTime())
                && java.util.Objects.equals(objectMapper.readTree(saved.getAttributes()),
                    objectMapper.readTree(incoming.getAttributes()));
    }

    private boolean spanAlreadyStored(SpanEntity span) {
        return span.getTraceId() != null && span.getSpanId() != null
                && spanRepository.existsByTraceIdAndSpanId(span.getTraceId(), span.getSpanId());
    }

    private boolean concurrentSpanSaved(SpanEntity span) {
        try {
            return spanAlreadyStored(span);
        } catch (org.springframework.dao.DataAccessException unavailable) {
            return false; // Preserve the original persistence failure when the verification read fails.
        }
    }

    private void enforceProcessAdmission(List<SpanEntity> spans) {
        List<SpanEntity> processSpans = spans.stream().filter(span -> span.getAttributes() != null
                && span.getAttributes().contains("\"" + ProcessVocabulary.SERVER_METADATA_KEY + "\"")).toList();
        if (processSpans.isEmpty()) return;
        if (traceProcessProperties != null && traceProcessProperties.isEnabled()
                && !traceProcessProperties.isRequireD02Window()) {
            return;
        }
        var decision = processDemoAdmission == null ? ProcessDemoAdmission.Decision.P0_UNBOUND
                : processDemoAdmission.reserve(processSpans);
        if (decision == ProcessDemoAdmission.Decision.READY) return;
        for (SpanEntity span : processSpans) {
            span.setAttributes(stripProcessEvents(span.getAttributes()));
            rejectionLedger.record(span.getSystemKey(), ProcessVocabulary.RECORD_EVENT_NAME, decision.name(), null);
        }
    }

    private static List<SpanEntity> inParentFirstOrder(List<SpanEntity> group) {
        if (group.size() < 2) return group;

        Map<String, Integer> firstById = new HashMap<>();
        for (int i = 0; i < group.size(); i++) {
            String id = group.get(i).getSpanId();
            if (id != null) firstById.putIfAbsent(id, i);
        }

        Map<String, Integer> lastById = new HashMap<>();
        Map<Integer, List<Integer>> dependents = new HashMap<>();
        int[] pending = new int[group.size()];
        var ready = new PriorityQueue<Integer>();
        for (int i = 0; i < group.size(); i++) {
            SpanEntity span = group.get(i);
            String parentId = span.getParentSpanId();
            Integer parent = parentId == null || parentId.isBlank() || parentId.chars().allMatch(c -> c == '0')
                    ? null : firstById.get(parentId);
            String id = span.getSpanId();
            Integer previous = id == null ? null : lastById.put(id, i);
            if (previous != null) {
                // Keep the existing first-successful-write policy for duplicate IDs.
                dependents.computeIfAbsent(previous, key -> new ArrayList<>()).add(i);
                pending[i]++;
            }
            if (parent != null && parent != i && !parent.equals(previous)) {
                dependents.computeIfAbsent(parent, key -> new ArrayList<>()).add(i);
                pending[i]++;
            }
            if (pending[i] == 0) ready.add(i);
        }
        if (dependents.isEmpty()) return group;

        // Repository writes are individually visible. Commit observed parents before their children.
        List<SpanEntity> ordered = new ArrayList<>(group.size());
        while (!ready.isEmpty()) {
            int index = ready.remove();
            ordered.add(group.get(index));
            for (int child : dependents.getOrDefault(index, List.of())) {
                if (--pending[child] == 0) ready.add(child);
            }
        }
        // A malformed cycle has no parent-first order. Keep ingesting its remaining rows.
        for (int i = 0; i < group.size(); i++) {
            if (pending[i] > 0) ordered.add(group.get(i));
        }
        return ordered;
    }

    public record ParseOutcome(int parsed, int failed, boolean partial) {
    }

    private void recordClockSkew(List<SpanEntity> spans) {
        if (!clockSkewDetectionEnabled || spans == null || spans.isEmpty()) {
            return;
        }
        Map<String, SpanEntity> bySpanId = new HashMap<>();
        for (SpanEntity span : spans) {
            if (span.getSpanId() != null) {
                bySpanId.put(span.getSpanId(), span);
            }
        }
        for (SpanEntity span : spans) {
            if (span.getDurationMs() != null && span.getDurationMs() < 0) {
                addClockSkewReason(span, "CLOCK_SKEW_NEGATIVE_DURATION");
                rejectionLedger.record(
                        span.getSystemKey(), span.getOperationName(), "CLOCK_SKEW_NEGATIVE_DURATION", null);
            }
            SpanEntity parent = span.getParentSpanId() == null ? null : bySpanId.get(span.getParentSpanId());
            if (parent != null && outsideParentInterval(span, parent)) {
                addClockSkewReason(span, "CLOCK_SKEW_OUT_OF_ORDER");
                addClockSkewReason(parent, "CLOCK_SKEW_OUT_OF_ORDER");
                rejectionLedger.record(
                        span.getSystemKey(), span.getOperationName(), "CLOCK_SKEW_OUT_OF_ORDER", null);
            }
        }
    }

    private boolean outsideParentInterval(SpanEntity child, SpanEntity parent) {
        long toleranceMs = Math.max(0L, clockSkewParentToleranceMs);
        // A queued consumer need not finish inside the publisher's lifetime.
        // Keep the start-order and negative-duration guards for both ends.
        boolean queued = DifyAsyncTiming.isDelivery(child, parent);
        return child.getStartTime() != null && parent.getStartTime() != null
                && child.getStartTime().isBefore(parent.getStartTime().minusMillis(toleranceMs))
                || !queued && child.getEndTime() != null && parent.getEndTime() != null
                && child.getEndTime().isAfter(parent.getEndTime().plusMillis(toleranceMs));
    }

    private static void addClockSkewReason(SpanEntity span, String reason) {
        String current = span.getClockSkewReason();
        if (current == null || current.isBlank()) {
            span.setClockSkewReason(reason);
        } else if (!List.of(current.split(",")).contains(reason)) {
            span.setClockSkewReason(current + "," + reason);
        }
    }

    /**
     * Build a SpanEntity from an OTLP span (without persisting).
     * Parsing and unit conversion strictly follow the OTLP spec:
     * nanoToMillis = ns/1e6, durationMs = endMs - startMs.
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.observability.ingest.DifyNativeAdmission difyNativeAdmission;

    private SpanEntity buildSpanEntity(OtlpTracePayload.Span span, String serviceName, String systemKey,
                                       String processProducer, OtlpMetricPayload.Scope scope, String difyRegistration)
            throws com.fasterxml.jackson.core.JsonProcessingException {
        SpanEntity entity = new SpanEntity();
        entity.setTraceId(span.getTraceId());
        entity.setSpanId(span.getSpanId());
        entity.setParentSpanId(span.getParentSpanId());
        entity.setServiceName(serviceName);
        entity.setSystemKey(systemKey);
        entity.setOperationName(maskingPolicy.boundedText(span.getName(), 128));
        entity.setKind(OtlpTracePayload.Span.kindName(span.getKind()));

        long startMs = OtlpTracePayload.Span.nanoToMillis(span.getStartTimeUnixNano());
        long endMs = OtlpTracePayload.Span.nanoToMillis(span.getEndTimeUnixNano());
        entity.setStartTime(Instant.ofEpochMilli(startMs));
        entity.setEndTime(Instant.ofEpochMilli(endMs));
        entity.setDurationMs(endMs - startMs);

        if (span.getStatus() != null) {
            entity.setStatusCode(span.getStatus().codeName());
        } else {
            entity.setStatusCode("UNSET");
        }

        if ("mobile-bank-jiuwen-java".equals(systemKey)) {
            span.setAttributes(OpenJiuwenCompletionPolicy.project(span.getAttributes(), objectMapper));
        }
        if (difyNativeAdmission != null && difyNativeAdmission.hasNativeCredential()) {
            var raw = span.getAttributes();
            if (span.getKind() == 4) entity.setKind("PRODUCER");
            if (span.getKind() == 5) entity.setKind("CONSUMER");
            if (difyNativeAdmission.validIdentityFields(raw)) entity.setDifyNativeRegistration(difyRegistration);
            var projected = com.observability.ingest.DifySpanProjection.from(
                    difyNativeAdmission, span.getName(), entity.getKind(), raw);
            applySpanAttributes(entity, projected.attributes(), List.of(), null, null);
            if (!difyNativeAdmission.workflowRole(span.getName(), scope)) entity.setOperationName(projected.operation());
            return entity;
        }
        applySpanAttributes(entity, span.getAttributes(), span.getEvents(), processProducer, scope);
        OtlpSpanSourceEnvelope.store(objectMapper, entity, span, scope, spanSourceV1Enabled, maskingPolicy);
        return entity;
    }

    // ==================== Logs 解析 ====================

    /**
     * 解析 OTLP Logs JSON �?H2 温层 + Redis recent list
     *
     * @return 成功解析�?logRecord 数量
     */
    public int parseLogs(OtlpLogPayload payload) { return parseLogs(payload,null); }

    public int parseLogs(OtlpLogPayload payload,com.observability.ingest.BankInputExecutionIdentity.NormalizedLogProjection projection) {
        if(projection!=null){
            if(executionIdentity==null)throw new com.observability.ingest.BankInputExecutionIdentity.ScopeDenied();
            executionIdentity.beginNormalizedLogs(projection,payload,objectMapper);
        }
        if (payload == null || payload.getResourceLogs() == null) {
            log.warn("[OtlpParser] Empty logs payload");
            return 0;
        }

        int parsed = 0;
        LogReceiptBatch receipts = LogReceiptBatch.current();
        for (var resourceLog : payload.getResourceLogs()) {
            if (resourceLog.getScopeLogs() == null) continue;

            for (var scopeLog : resourceLog.getScopeLogs()) {
                if (scopeLog.getLogRecords() == null) continue;
                Map<String, String> resourceAttributes = resourceLog.getResource() == null
                        ? Map.of() : resourceLog.getResource().attributeMap();

                for (var record : scopeLog.getLogRecords()) {
                    String systemKey = SystemResolution.UNKNOWN;
                    try {
                        // Never accept a record-level producer or tenant as a replacement for the resource.
                        Map<String, String> identity = new LinkedHashMap<>(resourceAttributes);
                        String code = attributeMap(record.getAttributes()).get("system_code");
                        if (code != null) identity.putIfAbsent("system_code", code);
                        SystemResolution resolution = resolutionFor(resourceLog.getServiceName(), identity);
                        if (!resolution.matched()) continue;
                        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                        if (auth != null && auth.getPrincipal() instanceof com.observability.security.IngestServicePrincipal token
                                && !token.allowsSystem(resolution.systemKey())) {
                            rejectionLedger.record(SystemResolution.UNKNOWN, "logs", "INGEST_SYSTEM_DENIED", null);
                            continue;
                        }
                        var inputExecution=com.observability.ingest.BankInputExecutionIdentity.typedGroup(record.getAttributes());
                        if(inputExecution!=null) {
                            if(record.getAttributes().size()>256)throw com.observability.ingest.BankInputExecutionIdentity.error("OTLP_ATTRIBUTE_LIMIT");
                            if(executionIdentity==null)throw new com.observability.ingest.BankInputExecutionIdentity.ScopeDenied();
                            if(projection==null) executionIdentity.authorizeAppLogTyped(resourceLog.getResource()==null?null:resourceLog.getResource().getAttributes(),scopeLog.getScope(),record);
                            else executionIdentity.authorizeNormalizedLog(projection,payload,resourceLog,scopeLog,record,objectMapper);
                        }
                        systemKey = inputExecution == null ? resolution.systemKey()
                                : com.observability.ingest.BankInputExecutionIdentity.SYSTEM;
                        // No trusted fallback clock. An observation is never the event itself.
                        long eventNanos = logClockNanos(record.getTimeUnixNano());
                        if (eventNanos <= 0) {
                            rejectionLedger.record(systemKey, "logs",
                                    eventNanos == 0 ? "LOG_EVENT_TIME_MISSING" : "LOG_EVENT_TIME_INVALID", null);
                            continue;
                        }
                        if (logClockNanos(record.getObservedTimeUnixNano()) < 0) {
                            rejectionLedger.record(systemKey, "logs", "LOG_OBSERVED_TIME_INVALID", null);
                            continue;
                        }
                        LogEntity entity = new LogEntity();
                        entity.setTraceId(record.getTraceId());
                        entity.setSpanId(record.getSpanId());
                        entity.setLevel(record.getNormalizedLevel());
                        entity.setServiceName(resourceLog.getServiceName());
                        entity.setSystemKey(systemKey);
                        String message = record.getMessage() == null ? "" : maskingPolicy.maskContent(record.getMessage(), false);
                        entity.setMessage(message);
                        entity.setTimestamp(Instant.ofEpochMilli(eventNanos / 1_000_000L));
                        var attributes = inputExecution == null ? record.getAttributes()
                                : com.observability.ingest.BankInputExecutionIdentity.without(record.getAttributes());
                        String ordinaryAttributes = boundedLogAttributes.serialize(
                                sanitizeAttributes(attributes, entity.getSystemKey()), maskingPolicy::maskText);
                        entity.setAttributes(com.observability.ingest.BankInputExecutionIdentity.attach(objectMapper,ordinaryAttributes,inputExecution,true));

                        try {
                            if (receipts == null) {
                                logRepository.save(entity);
                            } else {
                                var result = receipts.store(record, entity, logRepository);
                                if (result == LogReceiptBatch.Result.REPLAY) {
                                    parsed++; // acknowledged, with no second storage or publication
                                    continue;
                                }
                                if (result == LogReceiptBatch.Result.CONFLICT) {
                                    rejectionLedger.record(systemKey, "logs", "LOG_EVENT_ID_CONFLICT", null);
                                    continue;
                                }
                            }
                        } catch (RuntimeException failed) {
                            rejectionLedger.record(systemKey, "logs", "LOG_WRITE_FAILED", null);
                            log.warn("[OtlpParser] Log write failed, errorType={}", failed.getClass().getSimpleName());
                            continue;
                        }
                        // Legacy parsed count tracks save returns, not transaction commits or replay identity.
                        parsed++;

                        // 推送到 Redis recent list
                        try {
                            String logJson = objectMapper.writeValueAsString(Map.of(
                                    "traceId", entity.getTraceId() != null ? entity.getTraceId() : "",
                                    "level", entity.getLevel(),
                                    "message", entity.getMessage().length() > 200
                                            ? entity.getMessage().substring(0, 200) + "..." : entity.getMessage(),
                                    "serviceName", entity.getServiceName(),
                                    "timestamp", entity.getTimestamp().toString()
                            ));
                            publishRecentWhenCommitted(logJson);
                        } catch (JsonProcessingException e) {
                            log.debug("[OtlpParser] Failed to serialize log for Redis, errorType={}",
                                    e.getClass().getSimpleName());
                        } catch (RuntimeException e) {
                            log.warn("[OtlpParser] Recent log submission failed, errorType={}", e.getClass().getSimpleName());
                        }

                    } catch (com.observability.ingest.BankInputExecutionIdentity.ScopeDenied denied) {
                        rejectionLedger.record(SystemResolution.UNKNOWN, "logs", "INPUT_EXECUTION_SCOPE_DENIED", null);
                    } catch (Exception e) {
                        rejectionLedger.record(systemKey, "logs", "LOG_PARSE_FAILED", null);
                        log.warn("[OtlpParser] Failed to process log record, errorType={}",
                                e.getClass().getSimpleName());
                    }
                }
            }
        }

        log.info("[OtlpParser] Parsed {} log records", parsed);
        return parsed;
    }

    private void publishRecentWhenCommitted(String logJson) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            redisMetricsService.pushRecentLog(logJson);
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            log.warn("[OtlpParser] Active transaction without synchronization, skipping recent log");
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    redisMetricsService.pushRecentLog(logJson);
                } catch (RuntimeException failure) {
                    log.warn("[OtlpParser] Post-commit recent log submission failed, errorType={}",
                            failure.getClass().getSimpleName());
                }
            }
        });
    }

    /** Zero means absent (including the protobuf default), -1 means malformed or outside signed nanos. */
    private static long logClockNanos(String value) {
        if (value == null) return 0;
        if (value.isEmpty() || value.length() > 19) return -1;
        for (int i = 0; i < value.length(); i++) {
            char digit = value.charAt(i);
            if (digit < '0' || digit > '9') return -1;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }

    // ==================== Helpers ====================

    private static final int MAX_SPAN_ATTR_CHARS = 4096;
    private static final int MAX_GRAPH_DEFINITION_CHARS = 8192;
    /** 与 Agent 治理通道对齐：ai.io.* 不能再用 4096 从头截，否则会裁掉末条 USER / 历史。 */
    private static final int MAX_GOVERNED_IO_CHARS = 32768;

    static String storedSpanAttribute(String key, String value) {
        return storedSpanAttribute(key, value, null);
    }

    static String storedSpanAttribute(String key, String value, SpanEntity entity) {
        return storedSpanAttribute(key, value, entity, null);
    }

    static String storedSpanAttribute(String key, String value, SpanEntity entity, String spanGraphId) {
        if (value == null) {
            return "";
        }
        int max = spanAttributeCharLimit(key);
        if (value.length() <= max) {
            return value;
        }
        if ("graph.definition".equals(key)) {
            String reference = com.observability.ingest.GraphDefinitionArchive.remember(value);
            if (entity != null) {
                com.observability.ingest.GraphDefinitionArchive.persist(
                        entity.getSystemKey(), graphIdForArchive(value, spanGraphId), value);
            }
            return reference;
        }
        return value.substring(0, max) + "…[truncated]";
    }

    /** Reader looks up by the span's graph.id. A conflicting id inside the body is not stored. */
    private static String graphIdForArchive(String definition, String spanGraphId) {
        String fromBody = graphIdOf(definition);
        boolean spanPresent = spanGraphId != null && !spanGraphId.isBlank();
        if (spanPresent && fromBody != null && !fromBody.equals(spanGraphId)) {
            return null;
        }
        return spanPresent ? spanGraphId : fromBody;
    }

    private static String spanGraphIdOf(List<OtlpMetricPayload.Attribute> attrs) {
        if (attrs == null) {
            return null;
        }
        for (var attribute : attrs) {
            if (attribute == null || !"graph.id".equals(attribute.getKey()) || attribute.getValue() == null) {
                continue;
            }
            String graphId = attribute.getValue().getStringValue();
            if (graphId != null && !graphId.isBlank()) {
                return graphId.trim();
            }
        }
        return null;
    }

    private static String graphIdOf(String definition) {
        int marker = definition.indexOf("\"graphId\"");
        if (marker < 0) {
            return null;
        }
        int colon = definition.indexOf(':', marker);
        int quote = colon < 0 ? -1 : definition.indexOf('"', colon + 1);
        int end = quote < 0 ? -1 : definition.indexOf('"', quote + 1);
        if (quote < 0 || end <= quote) {
            return null;
        }
        String graphId = definition.substring(quote + 1, end).trim();
        return graphId.isEmpty() ? null : graphId;
    }

    static int spanAttributeCharLimit(String key) {
        if ("graph.definition".equals(key)) {
            return MAX_GRAPH_DEFINITION_CHARS;
        }
        if (isGovernedIoKey(key)) {
            return MAX_GOVERNED_IO_CHARS;
        }
        return MAX_SPAN_ATTR_CHARS;
    }

    static boolean isGovernedIoKey(String key) {
        return "ai.io.prompt".equals(key)
                || "ai.io.response".equals(key)
                || "graph.node.input".equals(key)
                || "graph.node.output".equals(key);
    }

    private static void assignGovernedColumn(SpanEntity entity, String key, String value) {
        switch (key) {
            case "ai.io.prompt" -> entity.setIoPromptMasked(value);
            case "ai.io.response" -> entity.setIoResponseMasked(value);
            case "graph.node.input" -> entity.setGraphNodeInput(value);
            case "graph.node.output" -> entity.setGraphNodeOutput(value);
            default -> {
            }
        }
    }

    /**
     * 安全地将 span 属性序列化为 JSON 字符串。
     * 手写拼接会因未转义换行/控制字符产生非法 JSON，导致后端解析失败、
     * 自定义属性（ai.io.prompt / ai.token.* / model.name 等）全部丢失。
     * 改用 ObjectMapper 序列化保证输出为合法 JSON。
     */
    private String buildAttributesJson(List<OtlpMetricPayload.Attribute> attrs) {
        return buildAttributesJson(attrs, null, null);
    }

    private void applySpanAttributes(SpanEntity entity,
                                     List<OtlpMetricPayload.Attribute> attrs,
                                     List<OtlpTracePayload.SpanEvent> events, String producer,
                                     OtlpMetricPayload.Scope scope) {
        List<OtlpTracePayload.SpanEvent> regularEvents = new ArrayList<>();
        List<ProcessEventValidator.RawEvent> processEvents = new ArrayList<>();
        List<ProcessEventValidator.RawEvent> fragmentPackets = new ArrayList<>();
        if (events != null) {
            for (OtlpTracePayload.SpanEvent event : events) {
                if (event == null || event.getName() == null || event.getName().isBlank()) {
                    continue;
                }
                if (event.getName().startsWith("obs.process.")) {
                    if (ProcessVocabulary.RECORD_EVENT_NAME.equals(event.getName())) {
                        processEvents.add(rawProcessEvent(event));
                    } else if (ReasoningFragmentEvidence.EVENT_NAME.equals(event.getName())) {
                        // Two packets are sufficient to mark the identity as ambiguous.
                        if (fragmentPackets.size() < 2) {
                            // Validate the wire list before rawProcessEvent can collapse duplicate keys.
                            var raw = event.getAttributes();
                            fragmentPackets.add(raw != null && raw.size() == 1
                                    ? rawProcessEvent(event)
                                    : new ProcessEventValidator.RawEvent(event.getName(), event.getTimeUnixNano(), Map.of()));
                        }
                    } else {
                        // 未知过程事件名整条丢弃，不保留内容。
                        rejectionLedger.record(entity.getSystemKey(), maskingPolicy.boundedText(event.getName(), 128), "RESERVED_PROCESS_EVENT", null);
                    }
                } else {
                    regularEvents.add(event);
                }
            }
        }
        String attributes = buildAttributesJson(
                sanitizeAttributes(attrs, entity.getSystemKey()), regularEvents, entity);
        if (!processEvents.isEmpty() && processEventValidator != null) {
            if (traceProcessProperties == null || traceProcessProperties.isEnabled()) {
                attributes = ingestProcessEvents(attributes, processEvents, fragmentPackets,
                        uniqueProcessProviderCall(attrs), entity, producer, scope);
            } else {
                // 开关关闭时不落过程内容（设计 §7：未启用过程事件丢弃内容并计受控诊断）。
                rejectionLedger.record(entity.getSystemKey(), ProcessVocabulary.RECORD_EVENT_NAME,
                        "CAPTURE_DISABLED", null);
            }
        }
        entity.setAttributes(attributes);
    }

    private String uniqueProcessProviderCall(List<OtlpMetricPayload.Attribute> attrs) {
        if (attrs == null) return null;
        String call = null;
        boolean seen = false;
        for (var attribute : attrs) {
            if (attribute == null || !ReasoningFragmentEvidence.CALL_ATTRIBUTE.equals(attribute.getKey())) continue;
            if (seen) return null;
            seen = true;
            call = attribute.getValue() == null ? null : attribute.getValue().getStringValue();
        }
        return call;
    }

    private ProcessEventValidator.RawEvent rawProcessEvent(OtlpTracePayload.SpanEvent event) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (event.getAttributes() != null) {
            for (OtlpMetricPayload.Attribute attribute : event.getAttributes()) {
                if (attribute == null || attribute.getKey() == null || attribute.getValue() == null) {
                    continue;
                }
                String value = attribute.getValue().getStringValue();
                if (value != null) {
                    attributes.put(attribute.getKey(), value);
                }
            }
        }
        return new ProcessEventValidator.RawEvent(event.getName(), event.getTimeUnixNano(), attributes);
    }

    /**
     * 过程事件首写：严格校验后只保存规范载荷；首个物理行写入时生成
     * {@code obs.process.server.v1} 元数据（期限 = min(首写+7d, 最早事件+7d)）。
     */
    private String ingestProcessEvents(String baseJson,
                                       List<ProcessEventValidator.RawEvent> events,
                                       List<ProcessEventValidator.RawEvent> fragmentPackets,
                                       String providerCallId,
                                       SpanEntity entity, String producer, OtlpMetricPayload.Scope scope) {
        Instant receivedAt = Instant.now(processRetentionClock == null ? Clock.systemUTC() : processRetentionClock);
        ProcessEventValidator.IngestOutcome outcome = processEventValidator.validateForIngest(
                events,
                new ProcessEventValidator.SpanContext(entity.getSystemKey(), entity.getServiceName(), producer,
                        scope == null ? null : scope.getName(), scope == null ? null : scope.getVersion(), entity.getSpanId()),
                receivedAt);
        for (String reason : outcome.reasonCodes()) {
            rejectionLedger.record(entity.getSystemKey(), ProcessVocabulary.RECORD_EVENT_NAME, reason, null);
        }
        if (!outcome.hasAccepted()) {
            return baseJson;
        }
        try {
            JsonNode parsed = objectMapper.readTree(baseJson);
            ObjectNode root = parsed != null && parsed.isObject() ? (ObjectNode) parsed : objectMapper.createObjectNode();
            ArrayNode storedEvents = root.has("otel.events") && root.get("otel.events").isArray()
                    ? (ArrayNode) root.get("otel.events") : root.putArray("otel.events");
            outcome.storedEvents().forEach(storedEvents::add);
            ObjectNode metadata = processMetadata(outcome, receivedAt, producer, scope);
            if (!fragmentPackets.isEmpty()) {
                JsonNode evidence = ReasoningFragmentEvidence.admit(objectMapper, fragmentPackets, outcome,
                        entity.getTraceId(), entity.getSpanId(), providerCallId);
                if (evidence != null) {
                    metadata.put("fragment_provider_call_id", providerCallId);
                    metadata.set(ReasoningFragmentEvidence.METADATA_KEY, evidence);
                } else {
                    rejectionLedger.record(entity.getSystemKey(), ReasoningFragmentEvidence.EVENT_NAME,
                            ReasoningFragmentEvidence.INVALID, null);
                }
            }
            root.put(ProcessVocabulary.SERVER_METADATA_KEY,
                    objectMapper.writeValueAsString(metadata));
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            // 元数据写入失败时不保留过程内容，避免产生不可判定期限的过程记录。
            rejectionLedger.record(entity.getSystemKey(), ProcessVocabulary.SERVER_METADATA_KEY,
                    "METADATA_UNAVAILABLE", null);
            log.warn("[OtlpParser] Process metadata write failed spanId={}, errorType={}",
                    entity.getSpanId(), e.getClass().getSimpleName());
            return stripProcessEvents(baseJson);
        }
    }

    private String processProducer(OtlpMetricPayload.Resource resource, String systemKey) {
        if (resource == null || resource.getAttributes() == null) {
            return null;
        }
        // Null is a missing legacy attribute. An empty value marks invalid or ambiguous identity
        // and must never enter legacy resolution.
        String producer = null;
        boolean serviceSeen = false;
        for (OtlpMetricPayload.Attribute attr : resource.getAttributes()) {
            if (attr == null) {
                continue;
            }
            if ("service.name".equals(attr.getKey())) {
                if (serviceSeen) {
                    return "";
                }
                serviceSeen = true;
            }
            if ("producer.id".equals(attr.getKey())) {
                if (producer != null || attr.getValue() == null || attr.getValue().getStringValue() == null) {
                    return "";
                }
                producer = attr.getValue().getStringValue();
            }
        }
        if (producer != null && (producer.isBlank() || systemDirectory == null
                || systemDirectory.systemKeyForProducer(producer).filter(systemKey::equals).isEmpty())) {
            return "";
        }
        return producer;
    }

    private ObjectNode processMetadata(ProcessEventValidator.IngestOutcome outcome, Instant receivedAt,
                                       String producer, OtlpMetricPayload.Scope scope) {
        Instant firstExpiry = receivedAt.plus(Duration.ofDays(7));
        Instant earliest = outcome.earliestAcceptedEventTime();
        Instant eventExpiry = (earliest == null ? receivedAt : earliest).plus(Duration.ofDays(7));
        Instant expiresAt = eventExpiry.isBefore(firstExpiry) ? eventExpiry : firstExpiry;

        ObjectNode meta = objectMapper.createObjectNode();
        meta.put("schema_version", ProcessVocabulary.SCHEMA_VERSION);
        meta.put("first_accepted_at", receivedAt.toString());
        meta.put("expires_at", expiresAt.toString());
        meta.put("process_payload_sha256", outcome.canonicalSha());
        meta.put("template_version", ProcessVocabulary.TEMPLATE_VERSION);
        meta.put("profile_ref", "process-profile-v1");
        if (producer != null) {
            meta.put("source_producer", producer);
        }
        meta.put("source_scope_name", scope.getName());
        meta.put("source_scope_version", scope.getVersion());
        meta.put("cleanup_state", "ACTIVE");
        meta.putArray("conflicts");
        ObjectNode counts = meta.putObject("ingest_counts");
        counts.put("accepted", outcome.accepted().size());
        counts.put("rejected", outcome.rejected());
        counts.put("dropped", outcome.dropped());
        counts.put("expired", outcome.expiredRecords());
        return meta;
    }

    private String stripProcessEvents(String baseJson) {
        try {
            JsonNode parsed = objectMapper.readTree(baseJson);
            if (parsed instanceof ObjectNode root && root.has("otel.events") && root.get("otel.events").isArray()) {
                ArrayNode events = (ArrayNode) root.get("otel.events");
                for (int i = events.size() - 1; i >= 0; i--) {
                    if (ProcessVocabulary.RECORD_EVENT_NAME.equals(events.get(i).path("name").asText(""))) {
                        events.remove(i);
                    }
                }
                if (events.isEmpty()) {
                    root.remove("otel.events");
                }
                root.remove(ProcessVocabulary.SERVER_METADATA_KEY);
                return objectMapper.writeValueAsString(root);
            }
        } catch (Exception ignored) {
            // 保持原始串由下游出口策略再剥离。
        }
        return baseJson;
    }

    /**
     * Applies the OpenJiuwen profile's key-level disposition before any attribute is persisted.
     * Values are still passed through the platform-wide PII masker at serialization time.
     */
    private List<OtlpMetricPayload.Attribute> sanitizeAttributes(
            List<OtlpMetricPayload.Attribute> attributes, String systemKey) {
        if (attributes == null || attributes.isEmpty()) {
            return List.of();
        }
        GovernedKeyGroups groups = null;
        try {
            groups = mappingRepository.require("openjiuwen-v1").governedKeyGroups();
        } catch (IllegalArgumentException missingOpenJiuwenProfile) {
            // A deployment without the OpenJiuwen profile still fails closed for its namespace below.
        }

        List<OtlpMetricPayload.Attribute> safe = new ArrayList<>(attributes.size());
        for (OtlpMetricPayload.Attribute attribute : attributes) {
            if (attribute == null || attribute.getKey() == null) {
                continue;
            }
            String key = attribute.getKey();
            if (key.startsWith("obs.process.")) {
                // 过程命名空间只允许出现在闭环事件里，普通属性一律拒绝并丢弃内容。
                rejectionLedger.record(systemKey, key, "RESERVED_PROCESS_ATTRIBUTE", null);
                continue;
            }
            if (IngestMaskingPolicy.isCredentialKey(key) || !key.equals(maskingPolicy.maskContent(key, false))) {
                continue;
            }
            if (key.startsWith("openjiuwen.")) {
                GovernedKeyGroups.Action action = groups == null
                        ? GovernedKeyGroups.Action.UNCLASSIFIED
                        : groups.classify(key);
                if (action == GovernedKeyGroups.Action.DROP) {
                    rejectionLedger.record(systemKey, key, "DROPPED_KEY", null);
                    continue;
                }
                if (action == GovernedKeyGroups.Action.UNCLASSIFIED) {
                    rejectionLedger.record(systemKey, key, "UNCLASSIFIED_KEY", null);
                    continue;
                }
            }
            if (List.of("user.id", "user_id", "userId").contains(key)
                    && attribute.getValue() != null && attribute.getValue().getStringValue() != null) {
                // Copy, never mutate the transport DTO; the same request may be retried.
                var governed = new OtlpMetricPayload.Attribute();
                governed.setKey(key);
                var value = new OtlpMetricPayload.Value();
                value.setStringValue(maskingPolicy.maskValue(key, attribute.getValue().getStringValue()));
                governed.setValue(value);
                safe.add(governed);
            } else {
                safe.add(attribute);
            }
        }
        return List.copyOf(safe);
    }

    private String buildAttributesJson(List<OtlpMetricPayload.Attribute> attrs,
                                       List<OtlpTracePayload.SpanEvent> events,
                                       SpanEntity governedTarget) {
        Map<String, Object> map = new LinkedHashMap<>();
        String spanGraphId = spanGraphIdOf(attrs);
        Map<String, String> auxiliary = new HashMap<>();
        boolean duplicateAuxiliaryKey = false;
        boolean auxiliarySpan = false;
        if (attrs != null && governedTarget != null) {
            for (var attribute : attrs) {
                String key = attribute.getKey();
                if (attribute.getValue() == null || !AuxModelIoSummary.DECLARATION_KEYS.contains(key)) continue;
                String value = attribute.getValue().getStringValue();
                if (value == null) continue;
                if (AuxModelSummaryService.isAuxModelSpan(Map.of(key, value))) auxiliarySpan = true;
                if (auxiliary.putIfAbsent(key, value) != null) duplicateAuxiliaryKey = true;
            }
        }
        if (duplicateAuxiliaryKey) auxiliary.remove(AuxModelIoSummary.SCHEMA_KEY);
        boolean unsafeGraphIdentity = attrs != null && attrs.stream()
                .filter(attribute -> attribute != null && attribute.getKey() != null
                        && attribute.getValue() != null)
                .anyMatch(attribute -> GraphIdentitySafety.isUnsafeIdentityAttribute(
                        attribute.getKey(), attribute.getValue().getStringValue(), objectMapper));
        if (attrs != null) {
            for (var a : attrs) {
                if (a.getKey() == null || GraphIdentitySafety.MARKER_KEY.equals(a.getKey())) continue;
                String v = a.getValue() != null ? a.getValue().getStringValue() : "";
                if (v == null) {
                    v = "";
                }
                v = maskingPolicy.maskValue(a.getKey(), v);
                if ("display.name".equals(a.getKey())) v = maskingPolicy.boundedText(v, 256);
                if (governedTarget != null && isGovernedIoKey(a.getKey())) {
                    if (auxiliarySpan) v = AuxModelIoSummary.validate(auxiliary, a.getKey(), v);
                    if (v != null) assignGovernedColumn(governedTarget, a.getKey(), v);
                    continue;
                }
                String stored = storedSpanAttribute(a.getKey(), v,
                        unsafeGraphIdentity ? null : governedTarget,
                        unsafeGraphIdentity ? null : spanGraphId);
                if (stored == null) {
                    continue;
                }
                var composite = a.getValue() == null ? null : a.getValue().getStructuredValue();
                if (composite != null && !a.getKey().startsWith("graph."))
                    map.put(a.getKey(), maskingPolicy.maskTree(a.getKey(), composite, false));
                else map.put(a.getKey(), stored);
            }
        }
        if (unsafeGraphIdentity) {
            map.put(GraphIdentitySafety.MARKER_KEY, GraphIdentitySafety.SENSITIVE_ID_REDACTED);
        }
        if (events != null && !events.isEmpty()) {
            List<Map<String, Object>> serialized = new ArrayList<>();
            for (OtlpTracePayload.SpanEvent event : events) {
                if (event == null || event.getName() == null || event.getName().isBlank()) {
                    continue;
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("name", maskingPolicy.maskContent(event.getName(), false));
                if (event.getTimeUnixNano() != null) {
                    one.put("timeUnixNano", event.getTimeUnixNano());
                }
                if (event.getAttributes() != null && !event.getAttributes().isEmpty()) {
                    try {
                        one.put("attributes", objectMapper.readTree(buildAttributesJson(
                                sanitizeAttributes(event.getAttributes(), governedTarget == null ? null : governedTarget.getSystemKey()),
                                null, null)));
                    } catch (com.fasterxml.jackson.core.JsonProcessingException invalidInternalJson) {
                        throw new IllegalArgumentException("INVALID_OTLP_EVENT_ATTRIBUTES");
                    }
                }
                try {
                    if (objectMapper.writeValueAsBytes(one).length <= 8192) serialized.add(one);
                    else rejectionLedger.record(governedTarget.getSystemKey(), "otel.events", "EVENT_BYTE_LIMIT", null);
                } catch (com.fasterxml.jackson.core.JsonProcessingException malformed) {
                    throw new IllegalArgumentException("INVALID_OTLP_EVENT_ATTRIBUTES");
                }
            }
            if (!serialized.isEmpty()) {
                map.put("otel.events", serialized);
            }
        }
        if (map.isEmpty()) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            log.debug("[OtlpParser] Failed to serialize span attributes, errorType={}",
                    e.getClass().getSimpleName());
            return "{}";
        }
    }

    private void saveMetric(String systemKey, String name, String tags, double value, String window, Instant ts) {
        try {
            MetricsAgg agg = new MetricsAgg(name, tags, value, window, ts);
            agg.setSystemKey(systemKey);
            metricsAggRepository.save(agg);
        } catch (Exception e) {
            log.warn("[OtlpParser] Failed to save legacy metric {}, errorType={}",
                    name, e.getClass().getSimpleName());
        }
    }

    private boolean isLatencyMetric(String name) {
        // 排除 JVM/Tomcat/系统/进程内部时长指标（如 jvm.gc.duration），避免污染「系统时延」P95
        if (name.startsWith("jvm.") || name.startsWith("tomcat.") || name.startsWith("system.") || name.startsWith("process.")) {
            return false;
        }
        return name.contains("latency") || name.contains("duration") || name.contains("response.time")
                || name.contains("http.server.request.duration");
    }

    private double legacyUnitScale(String metricName, String sourceUnit) {
        if ("s".equalsIgnoreCase(sourceUnit)
                || "second".equalsIgnoreCase(sourceUnit)
                || "seconds".equalsIgnoreCase(sourceUnit)) return 1_000.0;
        if ("ms".equalsIgnoreCase(sourceUnit)
                || "millisecond".equalsIgnoreCase(sourceUnit)
                || "milliseconds".equalsIgnoreCase(sourceUnit)) return 1.0;
        if (metricName != null && metricName.startsWith("ai.agent.")) return 1.0;
        if (metricName != null && !metricName.startsWith("llm.")
                && (metricName.endsWith(".duration") || metricName.endsWith(".latency"))) {
            return 1_000.0;
        }
        return 1.0;
    }

    /** Extract tags JSON from a dataPoint's attribute list */
    private String extractDataPointTags(List<OtlpMetricPayload.Attribute> attrs) {
        return buildAttributesJson(attrs);
    }

    static void validateDistribution(OtlpMetricPayload.HistogramDataPoint point, double count) {
        var bounds = point.getExplicitBounds();
        var buckets = point.getBucketCounts();
        if (point.getCount() == null || !point.getCount().matches("[0-9]+") || count > 9007199254740991L
                || !Double.isFinite(point.getSum()) || (count == 0 && point.getSum() != 0))
            throw new IllegalArgumentException("INVALID_HISTOGRAM_VALUE");
        if (buckets == null || buckets.isEmpty()) {
            if (bounds != null && !bounds.isEmpty()) throw new IllegalArgumentException("INVALID_BUCKET_SHAPE");
            return;
        }
        if (buckets.size() != 1 + (bounds == null ? 0 : bounds.size()))
            throw new IllegalArgumentException("INVALID_BUCKET_SHAPE");
        long remaining = (long) count;
        double previous = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < buckets.size(); i++) {
            Long n = buckets.get(i);
            if (n == null || n < 0 || n > remaining) throw new IllegalArgumentException("INVALID_BUCKET_COUNT");
            remaining -= n;
            if (i == buckets.size()-1) break;
            Double bound = bounds.get(i);
            if (bound == null || !Double.isFinite(bound) || bound <= previous)
                throw new IllegalArgumentException("INVALID_BUCKET_BOUND");
            previous = bound;
        }
        if (remaining != 0) throw new IllegalArgumentException("INVALID_BUCKET_COUNT");
    }

    private double nativeCounterValue(String metricName, OtlpMetricPayload.SumDataPoint point, String systemKey) {
        String target = profileFor(systemKey).resolve(metricName, attributeMap(point.getAttributes())).metricId();
        if ("AGT-020".equals(target) || "bank.jiuwen.tool.execution.count".equals(metricName)
                || "ai.agent.tool.execution.count".equals(metricName)) return point.requireNativeLongCounterValue();
        if ("mobile-bank-jiuwen-java".equals(systemKey) && ("RUN-011".equals(target) || "RUN-012".equals(target))) {
            try { return point.requireNativeLongCounterValue(); }
            catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("GENAI_TOKEN_SAFE_INTEGER_REQUIRED", invalid); }
        }
        return point.requireOtlpNumberValue();
    }

    private record NativeToolSource(String scopeName, Map<String, String> resourceAttributes) { }

    private static NativeToolSource nativeToolSource(OtlpMetricPayload.ResourceMetric resource, OtlpMetricPayload.ScopeMetric scope) {
        return new NativeToolSource(scope.getScope() == null ? null : scope.getScope().getName(),
                resource.getResource() == null ? Map.of() : resource.getResource().attributeMap());
    }

    /** Governed count source contract, not a cryptographic trust assertion about machine-token holders. */
    private void requireNativeToolSource(String rawName, SemanticMappingProfile profile, String systemKey,
                                         NativeToolSource source, List<OtlpMetricPayload.Attribute> rawAttributes, Map<String,String> attributes,
                                         MetricInstrument instrument, MetricAggregationTemporality temporality,
                                         boolean monotonic, Double value) {
        boolean identity = "bank.jiuwen.tool.execution.count".equals(rawName)
                && "openjiuwen-v1".equals(profile.name()) && "mobile-bank-jiuwen-java".equals(systemKey)
                && source != null && "bank.native-execution".equals(source.scopeName())
                && systemKey.equals(source.resourceAttributes().get("system_key")) && systemDirectory != null;
        String producer = source == null ? null : source.resourceAttributes().get("producer.id");
        if (!identity || producer == null || producer.isBlank()
                || !systemDirectory.systemKeyForProducer(producer).filter(systemKey::equals).isPresent()
                || systemDirectory.systems().stream().filter(system -> systemKey.equals(system.systemKey())
                        && "ACTIVE".equals(system.status()) && "openjiuwen-v1".equals(system.mappingProfile())).count() != 1) {
            throw new IllegalArgumentException("NATIVE_TOOL_SOURCE_OWNER_REQUIRED");
        }
        String tool = attributes.get("tool_name");
        if (rawAttributes == null || rawAttributes.size() != 1 || rawAttributes.get(0) == null
                || !"tool_name".equals(rawAttributes.get(0).getKey()) || rawAttributes.get(0).getValue() == null
                || !rawAttributes.get(0).getValue().hasExactStringValue()
                || !attributes.keySet().equals(Set.of("tool_name")) || tool == null
                || !tool.matches("[A-Za-z][A-Za-z0-9_.:-]{0,63}")
                || instrument != MetricInstrument.COUNTER || !monotonic
                || (temporality != MetricAggregationTemporality.DELTA && temporality != MetricAggregationTemporality.CUMULATIVE)
                || value == null || !Double.isFinite(value) || value < 0 || value > 9_007_199_254_740_991d
                || Math.rint(value) != value) {
            throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_SHAPE_REQUIRED");
        }
    }

    /** R2 Java provider Token owner; preserve generic/non-Java and existing Tool contracts. */
    private void requireGenAiTokenSource(String rawName, SemanticMappingProfile profile, String systemKey,
            NativeToolSource source, MetricInstrument instrument, MetricAggregationTemporality temporality,
            boolean monotonic, Double value) {
        String producer = source == null ? null : source.resourceAttributes().get("producer.id");
        if (!"gen_ai.client.token.usage".equals(rawName) || !"openjiuwen-v1".equals(profile.name())
                || source == null || !"openjiuwen.gen_ai.model.v1".equals(source.scopeName())
                || !systemKey.equals(source.resourceAttributes().get("system_key"))
                || producer == null || producer.isBlank() || systemDirectory == null
                || !systemDirectory.systemKeyForProducer(producer).filter(systemKey::equals).isPresent()
                || systemDirectory.systems().stream().filter(system -> systemKey.equals(system.systemKey())
                    && "ACTIVE".equals(system.status()) && "openjiuwen-v1".equals(system.mappingProfile())).count() != 1) {
            throw new IllegalArgumentException("GENAI_TOKEN_SOURCE_OWNER_REQUIRED");
        }
        if (instrument != MetricInstrument.COUNTER || temporality != MetricAggregationTemporality.CUMULATIVE
                || !monotonic || value == null || !Double.isFinite(value) || value < 0d
                || value > 9_007_199_254_740_991d || Math.rint(value) != value) {
            throw new IllegalArgumentException("GENAI_TOKEN_COUNTER_SHAPE_REQUIRED");
        }
    }

    private static void requireGenAiTokenTime(String start, String end) {
        try { requireNativeCounterTime(start, end); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("GENAI_TOKEN_COUNTER_TIME_REQUIRED", invalid); }
    }

    private static void requireNativeCounterTime(String start, String end) {
        try {
            if (start == null || end == null || !start.matches("[1-9][0-9]{0,18}")
                    || !end.matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(start) > Long.parseLong(end)) {
                throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_TIME_REQUIRED");
            }
        } catch (NumberFormatException invalidTime) {
            throw new IllegalArgumentException("NATIVE_TOOL_COUNTER_TIME_REQUIRED");
        }
    }

    private void ingestGovernedMetric(
            String metricName,
            String sourceUnit,
            List<OtlpMetricPayload.Attribute> attributes,
            String startTimeUnixNano,
            String timeUnixNano,
            Double value,
            Double count,
            Double sum,
            Double p50,
            Double p95,
            Double p99,
            List<Long> bucketCounts,
            List<Double> explicitBounds,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality,
            boolean monotonic,
            Instant fallbackNow,
            String systemKey,
            String sourceSeriesKey, NativeToolSource source) {
        if (instrument == MetricInstrument.COUNTER && monotonic && value != null && value < 0d) {
            throw new IllegalArgumentException("MONOTONIC_COUNTER_NEGATIVE");
        }
        // Bank model timing is a diagnostic observation, never a second RUN-005 truth owner.
        // Use the resolved system, not a resource attribute, and reject before legacy projection too.
        requireTruthMetricSource(metricName, null, systemKey, source);
        Map<String, String> attributeMap = new LinkedHashMap<>(attributeMap(attributes));
        SemanticMappingProfile profile = profileFor(systemKey);
        applyValueFormats(profile, attributeMap, systemKey);
        ResolvedMapping mapped = profile.resolve(metricName, attributeMap);
        String metricId = mapped.metricId();
        requireTruthMetricSource(metricName, metricId, systemKey, source);
        if ("RUN-004".equals(metricId) && "false".equalsIgnoreCase(attributeMap.get("streaming"))) {
            throw new IllegalArgumentException("NON_STREAMING_TTFT_EXCLUDED");
        }
        if ("mobile-bank-jiuwen-java".equals(systemKey) && ("RUN-011".equals(metricId) || "RUN-012".equals(metricId))) {
            requireGenAiTokenSource(metricName, profile, systemKey, source, instrument, temporality, monotonic, value);
            requireGenAiTokenTime(startTimeUnixNano, timeUnixNano);
        }
        if ("AGT-020".equals(metricId) || "ai.agent.tool.execution.count".equals(metricName)) {
            if ("bank.jiuwen.tool.execution.count".equals(metricName)
                    || "ai.agent.tool.execution.count".equals(metricName)) {
                requireNativeToolSource(metricName, profile, systemKey, source, attributes, attributeMap,
                        instrument, temporality, monotonic, value);
                requireNativeCounterTime(startTimeUnixNano, timeUnixNano);
            } else {
                requireUnifiedToolCounter(attributeMap, instrument, temporality, monotonic, value);
            }
        }
        if (LlmLifecycleProjection.isInternalMetricId(metricId)) {
            ingestRawLlmLifecycleCounter(metricId, metricName, sourceUnit, attributeMap,
                    value, instrument, temporality, monotonic, startTimeUnixNano, timeUnixNano,
                    fallbackNow, systemKey, sourceSeriesKey, profile);
            return;
        }
        if (Wave5RawLifecycleProjection.isInternalMetricId(metricId)) {
            ingestWave5RawCounter(metricId, metricName, sourceUnit, attributeMap,
                    value, instrument, temporality, monotonic, startTimeUnixNano, timeUnixNano,
                    fallbackNow, systemKey, sourceSeriesKey, profile);
            return;
        }
        if (mapped.renameCanonicalTo() != null && !mapped.renameCanonicalTo().isBlank()) {
            metricName = mapped.renameCanonicalTo();
        }
        if (!mapped.fixedTags().isEmpty()) {
            attributeMap.putAll(mapped.fixedTags());
        }
        if (metricId == null && !metricCatalog.governsCanonicalName(metricName)) {
            if (fixedAdmission) throw new IllegalArgumentException("UNMAPPED");
            rejectionLedger.record(systemKey, metricName, "UNMAPPED", null);
            return;
        }
        MetricInstrument effectiveInstrument = "distribution_summary".equals(
                attributeMap.get("ai.metric.kind"))
                ? MetricInstrument.DISTRIBUTION_SUMMARY
                : instrument;
        BackendMetricCatalog.ResolvedMetric resolved = metricCatalog.resolveForIngest(
                metricName, metricId, effectiveInstrument, sourceUnit, attributeMap);
        if (fixedAdmission && Set.of("RUN-011","RUN-012","REL-016").contains(resolved.metricId())
                && (value == null || value < 0 || value > 9007199254740991L || value != Math.rint(value)))
            throw new IllegalArgumentException("COUNT_SAFE_INTEGER_REQUIRED");
        if ("REL-015".equals(resolved.metricId())) {
            String dependency = resolved.tags().get("dependency");
            if (dependency != null && !Wave5RawLifecycleProjection.ALLOWED_DEPENDENCIES.contains(dependency)) {
                throw new IllegalArgumentException("REL_015_DEPENDENCY_NOT_ALLOWED");
            }
        }
        // A profile may leave the ID absent and let the catalog resolve a canonical name.
        // The final authoritative ID must pass the same owner gate before any side effect.
        requireTruthMetricSource(metricName, resolved.metricId(), systemKey, source);
        // Reject only catalog-confirmed durations, before either fact or legacy projection.
        // The outer point-level rejection path preserves healthy siblings and records once.
        if (resolved.instrument() == MetricInstrument.TIMER
                && ((value != null && value < 0d) || (sum != null && sum < 0d))) {
            throw new NegativeLatencyObservation();
        }
        double unitScale = resolved.unitScale();
        Instant windowEnd = fromUnixNano(timeUnixNano, fallbackNow);
        Instant windowStart = fromUnixNano(startTimeUnixNano, windowEnd.minusSeconds(60));
        if (windowStart.isAfter(windowEnd)) {
            windowStart = windowEnd.minusSeconds(60);
        }
        List<Long> normalizedCounts = bucketCounts == null
                ? List.of()
                : bucketCounts.stream().map(valuePart -> valuePart == null ? 0L : valuePart).toList();
        List<Double> normalizedBounds = explicitBounds == null
                ? List.of()
                : explicitBounds.stream().map(bound -> bound * unitScale).toList();
        MetricObservation observation = MetricObservation.createRaw(
                resolved.metricId(),
                resolved.canonicalName(),
                windowStart,
                windowEnd,
                "raw",
                value == null ? null : value * unitScale,
                count,
                sum == null ? null : sum * unitScale,
                p50 == null ? null : p50 * unitScale,
                p95 == null ? null : p95 * unitScale,
                p99 == null ? null : p99 * unitScale,
                normalizedCounts,
                normalizedBounds,
                resolved.tags(),
                effectiveInstrument,
                temporality,
                "otlp",
                MetricDataStatus.FRESH,
                windowEnd).withSystemKey(systemKey).withSourceSeriesKey(sourceSeriesKey);
        if ("RUN-005".equals(resolved.metricId())) {
            boolean verifiedStart;
            try {
                verifiedStart = startTimeUnixNano != null && timeUnixNano != null
                        && startTimeUnixNano.matches("[1-9][0-9]{0,18}") && timeUnixNano.matches("[1-9][0-9]{0,18}")
                        && Long.parseLong(startTimeUnixNano) <= Long.parseLong(timeUnixNano);
            } catch (NumberFormatException invalidStart) { verifiedStart = false; }
            observation = observation.withNormalizedUnit(metricCatalog.describe(resolved.metricId()).unit(), verifiedStart);
        }
        if (m3Dify && com.observability.metrics.AnswerFeedbackFunnelQuery.supports(resolved.metricId()))
            throw new ObservationOnlySource();
        if (online != null && online.governs(systemKey, resolved.metricId())) {
            online.submit(observation, attributeMap(attributes), startTimeUnixNano, timeUnixNano);
            return;
        }
        try {
            metricIngestPort.ingest(observation);
        } catch (MetricObservation.Conflict | MetricObservation.CumulativeDecrease conflict) {
            throw conflict;
        } catch (MetricIngestException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw e;
        } catch (RuntimeException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw new MetricIngestException("Authoritative metric fact write failed", e);
        }
    }

    private void ingestRawLlmLifecycleCounter(
            String metricId,
            String metricName,
            String sourceUnit,
            Map<String, String> attributes,
            Double value,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality,
            boolean monotonic,
            String startTimeUnixNano,
            String timeUnixNano,
            Instant fallbackNow,
            String systemKey,
            String sourceSeriesKey,
            SemanticMappingProfile profile) {
        if (!(SemanticMappingRepository.LEGACY_PROFILE.equals(profile.name()) || "openjiuwen-v1".equals(profile.name()))
                || !metricId.equals(LlmLifecycleProjection.metricIdFor(metricName))) {
            throw new IllegalArgumentException("LLM lifecycle projection requires an exact approved source mapping");
        }
        if (instrument != MetricInstrument.COUNTER || !monotonic
                || (temporality != MetricAggregationTemporality.DELTA
                    && temporality != MetricAggregationTemporality.CUMULATIVE)) {
            throw new IllegalArgumentException("LLM lifecycle source must be a monotonic OTLP Sum counter");
        }
        if (sourceUnit != null && !sourceUnit.isBlank() && !"1".equals(sourceUnit.trim())) {
            throw new IllegalArgumentException("LLM lifecycle counter unit must be dimensionless");
        }
        if (value == null || !Double.isFinite(value) || value < 0d || Math.rint(value) != value || value > 9_007_199_254_740_991d) {
            throw new IllegalArgumentException("LLM lifecycle counter value must be a non-negative safe integer");
        }
        Map<String, String> tags = LlmLifecycleProjection.projectTags(metricName, attributes);
        if (!tags.containsKey(LlmLifecycleProjection.MODEL_TAG)
                || (LlmLifecycleProjection.RAW_CALL_FAILED_NAME.equals(metricName)
                    && !tags.containsKey(LlmLifecycleProjection.ERROR_TYPE_TAG))) {
            throw new IllegalArgumentException("LLM lifecycle counter is missing a required bounded dimension");
        }
        String provenance = "otlp-map-" + profile.semanticMappingVersion();
        if (provenance.length() > 32) {
            throw new IllegalArgumentException("LLM lifecycle mapping provenance exceeds storage limit");
        }
        Instant windowEnd = fromUnixNano(timeUnixNano, fallbackNow);
        // A missing start time is not evidence of a first nonzero increment in this window.
        Instant windowStart = fromUnixNano(startTimeUnixNano, Instant.EPOCH);
        if (windowStart.isAfter(windowEnd) || windowStart.isBefore(Instant.EPOCH)) windowStart = Instant.EPOCH;
        MetricObservation observation = MetricObservation.createRaw(
                metricId, metricName, windowStart, windowEnd, "raw", value,
                null, null, null, null, null, List.of(), List.of(), tags,
                MetricInstrument.COUNTER, temporality, "otlp", MetricDataStatus.FRESH,
                windowEnd).withSystemKey(systemKey).withSourceSeriesKey(sourceSeriesKey)
                .withSourceProvenance(provenance);
        try {
            metricIngestPort.ingest(observation);
        } catch (MetricIngestException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw e;
        } catch (RuntimeException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw new MetricIngestException("Authoritative metric fact write failed", e);
        }
    }

    private static void requireUnifiedToolCounter(
            Map<String, String> attributes,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality,
            boolean monotonic,
            Double value) {
        String tool = attributes.get("tool_name");
        if (tool == null || !tool.matches("[A-Za-z][A-Za-z0-9_.:-]{0,63}")
                || instrument != MetricInstrument.COUNTER || !monotonic
                || (temporality != MetricAggregationTemporality.DELTA
                    && temporality != MetricAggregationTemporality.CUMULATIVE)
                || value == null || !Double.isFinite(value) || value < 0
                || value > 9_007_199_254_740_991d || Math.rint(value) != value) {
            throw new IllegalArgumentException("UNIFIED_TOOL_COUNTER_SHAPE_REQUIRED");
        }
    }

    private void ingestWave5RawCounter(
            String metricId,
            String metricName,
            String sourceUnit,
            Map<String, String> attributes,
            Double value,
            MetricInstrument instrument,
            MetricAggregationTemporality temporality,
            boolean monotonic,
            String startTimeUnixNano,
            String timeUnixNano,
            Instant fallbackNow,
            String systemKey,
            String sourceSeriesKey,
            SemanticMappingProfile profile) {
        if (!metricId.equals(Wave5RawLifecycleProjection.metricIdFor(metricName))) {
            throw new IllegalArgumentException("Wave-5 raw lifecycle metric identity mismatch");
        }
        if (instrument != MetricInstrument.COUNTER || !monotonic
                || (temporality != MetricAggregationTemporality.DELTA
                    && temporality != MetricAggregationTemporality.CUMULATIVE)) {
            throw new IllegalArgumentException("Wave-5 raw lifecycle source must be a monotonic OTLP Sum counter");
        }
        if (sourceUnit != null && !sourceUnit.isBlank()
                && !"1".equals(sourceUnit.trim()) && !"{call}".equals(sourceUnit.trim())) {
            throw new IllegalArgumentException("Wave-5 raw lifecycle counter unit must be dimensionless");
        }
        if (value == null || !Double.isFinite(value) || value < 0d) {
            throw new IllegalArgumentException("Wave-5 raw lifecycle counter value must be finite and non-negative");
        }
        Map<String, String> tags = Wave5RawLifecycleProjection.projectTags(metricName, attributes);
        String provenance = "otlp-map-" + profile.semanticMappingVersion();
        if (provenance.length() > 32) {
            provenance = provenance.substring(0, 32);
        }
        Instant windowEnd = fromUnixNano(timeUnixNano, fallbackNow);
        Instant windowStart = fromUnixNano(startTimeUnixNano, windowEnd.minusSeconds(60));
        if (windowStart.isAfter(windowEnd)) {
            windowStart = windowEnd.minusSeconds(60);
        }
        MetricObservation observation = MetricObservation.createRaw(
                metricId, metricName, windowStart, windowEnd, "raw", value,
                null, null, null, null, null, List.of(), List.of(), tags,
                MetricInstrument.COUNTER, temporality, "otlp", MetricDataStatus.FRESH,
                windowEnd).withSystemKey(systemKey).withSourceSeriesKey(sourceSeriesKey)
                .withSourceProvenance(provenance);
        try {
            metricIngestPort.ingest(observation);
        } catch (MetricIngestException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw e;
        } catch (RuntimeException e) {
            rejectionLedger.record(systemKey, metricName, "PERSIST_FAILED", e);
            throw new MetricIngestException("Authoritative metric fact write failed", e);
        }
    }

    private static void requireTruthMetricSource(
            String rawName, String mappedId, String resolvedSystem, NativeToolSource source) {
        if (!"mobile-bank-jiuwen-java".equals(resolvedSystem)) return;
        if ("bank.jiuwen.llm.execution.duration".equals(rawName)
                || ("RUN-005".equals(mappedId) && source != null
                    && "bank.native-execution".equals(source.scopeName()))) {
            throw new ObservationOnlySource();
        }
    }

    private static final class ObservationOnlySource extends IllegalArgumentException {
        private ObservationOnlySource() { super("Bank model timing is observation only"); }
    }

    private static final class NegativeLatencyObservation extends IllegalArgumentException {
        private NegativeLatencyObservation() { super("Timer observation cannot have negative latency"); }
    }

    private void ingestRawRagHitRate(
            List<OtlpMetricPayload.Attribute> attributes,
            String startTimeUnixNano,
            String timeUnixNano,
            Double value,
            Double count,
            Double sum,
            List<Long> bucketCounts,
            List<Double> explicitBounds,
            MetricAggregationTemporality temporality,
            Instant fallbackNow, String systemKey, String sourceSeriesKey) {
        if (count == null || count <= 0 || value == null || !Double.isFinite(value)
                || value < 0d || value > 1d || sum == null || !Double.isFinite(sum)
                || sum < 0d || sum > count) {
            throw new IllegalArgumentException("RAG hit-rate samples must be finite binary observations");
        }
        Instant windowEnd = fromUnixNano(timeUnixNano, fallbackNow);
        Instant windowStart = fromUnixNano(startTimeUnixNano, windowEnd.minusSeconds(60));
        if (windowStart.isAfter(windowEnd)) {
            windowStart = windowEnd.minusSeconds(60);
        }
        List<Long> normalizedCounts = bucketCounts == null
                ? List.of()
                : bucketCounts.stream().map(item -> item == null ? 0L : item).toList();
        List<Double> normalizedBounds = explicitBounds == null
                ? List.of()
                : explicitBounds.stream().map(item -> item == null ? 0d : item).toList();
        MetricObservation observation = MetricObservation.createRaw(
                RagHitRateProjection.RAW_METRIC_ID,
                RagHitRateProjection.RAW_CANONICAL_NAME,
                windowStart,
                windowEnd,
                "raw",
                value,
                count,
                sum,
                null,
                null,
                null,
                normalizedCounts,
                normalizedBounds,
                RagHitRateProjection.projectTags(attributeMap(attributes)),
                MetricInstrument.DISTRIBUTION_SUMMARY,
                temporality,
                "otlp",
                MetricDataStatus.FRESH,
                windowEnd).withSystemKey(systemKey).withSourceSeriesKey(sourceSeriesKey);
        try {
            metricIngestPort.ingest(observation);
        } catch (MetricIngestException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new MetricIngestException("Authoritative RAG hit-rate fact write failed", e);
        }
    }

    private Map<String, String> attributeMap(List<OtlpMetricPayload.Attribute> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (OtlpMetricPayload.Attribute attribute : attributes) {
            if (attribute.getKey() == null || attribute.getValue() == null) {
                continue;
            }
            String value = attribute.getValue().getStringValue();
            if (value != null) {
                result.put(attribute.getKey(), value);
            }
        }
        return Map.copyOf(result);
    }

    private SystemResolution resolutionFor(String serviceName, Map<String, String> resourceAttributes) {
        SystemResolution resolution = systemResolver == null
                ? SystemResolution.unregistered() : systemResolver.resolveResource(serviceName, resourceAttributes);
        if (!resolution.matched()) {
            rejectionLedger.record(resolution.systemKey(),
                    serviceName == null ? "" : serviceName,
                    SystemResolution.CONFLICTING_IDENTITY.equals(resolution.reasonCode()) ? resolution.reasonCode() : "UNREGISTERED_SYSTEM", null);
        }
        return resolution;
    }

    private SemanticMappingProfile profileFor(String systemKey) {
        String profileName = SemanticMappingRepository.LEGACY_PROFILE;
        if (systemDirectory != null && systemKey != null) {
            profileName = systemDirectory.systems().stream()
                    .filter(system -> systemKey.equals(system.systemKey()))
                    .map(system -> system.mappingProfile())
                    .findFirst()
                    .orElse(SemanticMappingRepository.LEGACY_PROFILE);
        }
        return mappingRepository.active(profileName);
    }

    private void applyValueFormats(SemanticMappingProfile profile, Map<String, String> attributes, String systemKey) {
        if (profile.valueFormats().isEmpty() || attributes.isEmpty()) {
            return;
        }
        for (Map.Entry<String, ValueFormat> entry : profile.valueFormats().entrySet()) {
            if (entry.getValue() != ValueFormat.PYTHON_REPR) {
                continue;
            }
            String raw = attributes.get(entry.getKey());
            if (raw == null) {
                raw = attributes.get(profile.strip(entry.getKey()));
            }
            if (raw == null) {
                continue;
            }
            PythonReprParser.ParseResult parsed = PythonReprParser.parse(raw);
            if (parsed.fallback()) {
                rejectionLedger.record(systemKey, entry.getKey(), "VALUE_FORMAT_FALLBACK", null);
            }
        }
    }

    private Instant fromUnixNano(String value, Instant fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            BigInteger[] parts = new BigInteger(value).divideAndRemainder(BigInteger.valueOf(1_000_000_000L));
            return Instant.ofEpochSecond(parts[0].longValueExact(), parts[1].longValueExact());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private double parseCount(String countStr) {
        if (countStr == null) return 0;
        try { return Double.parseDouble(countStr); }
        catch (NumberFormatException e) { return 0; }
    }

    /** �?tags JSON 中提取意图并更新 Redis 分布 */
    /**
     * 从直方图桶估算分位数（线性插值）。
     * OTLP histogram: bucketCounts 有 N+1 个桶，explicitBounds 有 N 个上界；
     * bucketCounts[0] 覆盖 (-inf, bounds[0]]，bucketCounts[i] 覆盖 (bounds[i-1], bounds[i]]，
     * 最后一个桶覆盖 (bounds[N-1], +inf)。对非负时延取 0 为下界。
     */
    private double histogramPercentile(OtlpMetricPayload.HistogramDataPoint dp, double p) {
        List<Long> bucketCounts = dp.getBucketCounts();
        List<Double> explicitBounds = dp.getExplicitBounds();
        if (bucketCounts == null || bucketCounts.isEmpty()) return 0.0;

        long total = 0;
        for (Long c : bucketCounts) total += (c != null ? c : 0);
        if (total == 0) return 0.0;

        double rank = p * total;
        long cum = 0;
        double lowerBound = 0.0;
        for (int i = 0; i < bucketCounts.size(); i++) {
            long count = bucketCounts.get(i) != null ? bucketCounts.get(i) : 0;
            double upperBound = (explicitBounds != null && i < explicitBounds.size())
                    ? (explicitBounds.get(i) != null ? explicitBounds.get(i) : Double.POSITIVE_INFINITY)
                    : Double.POSITIVE_INFINITY;
            // 20260828 修复: 原实现 rank 落入 count=0 的空桶时直接 return upperBound，
            // 导致直方图稀疏时 p50/p95 输出桶边界假值（实测 p50=p95=1000.0）。
            // 空桶内没有样本，正确语义是跳过并继续累计，在首个覆盖 rank 的非空桶内插值。
            if (count == 0) {
                cum = nextCumSafe(cum, count);
                lowerBound = upperBound;
                continue;
            }
            long nextCum = cum + count;
            if (nextCum >= rank) {
                if (Double.isInfinite(upperBound)) {
                    double step = lowerBound == 0.0 ? 1.0 : lowerBound * 0.1;
                    return lowerBound + step;
                }
                double fraction = (rank - cum) / count;
                return lowerBound + fraction * (upperBound - lowerBound);
            }
            cum = nextCum;
            lowerBound = upperBound;
        }
        return lowerBound;
    }

    private static long nextCumSafe(long cum, long count) {
        return cum + count;
    }

    private void extractAndUpdateIntent(String tags) {
        try {
            var node = objectMapper.readTree(tags);
            if (node.has("intent")) {
                redisMetricsService.updateIntentDistribution(node.get("intent").asText());
            }
            if (node.has("domain")) {
                redisMetricsService.updateIntentDistribution(node.get("domain").asText());
            }
        } catch (Exception e) {
            log.debug("[OtlpParser] Failed to extract intent from tags, errorType={}",
                    e.getClass().getSimpleName());
        }
    }

    /** �?trace 摘要推入 Redis recent list */
    private void pushRecentTrace(String traceId, String serviceName, String operationName) {
        try {
            String traceJson = objectMapper.writeValueAsString(Map.of(
                    "traceId", safeSubstring(traceId, 32),
                    "serviceName", serviceName,
                    "operationName", operationName,
                    "timestamp", Instant.now().toString()
            ));
            redisMetricsService.pushRecentTrace(traceJson);
        } catch (JsonProcessingException e) {
            log.debug("[OtlpParser] Failed to serialize trace recent, errorType={}",
                    e.getClass().getSimpleName());
        }
    }

    private String safeSubstring(String s, int maxLen) {
        if (s == null) return "";
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }


}
