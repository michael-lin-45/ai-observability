package com.observability.legacyfixture;

import com.observability.service.RedisMetricsService;
import com.observability.service.SpanDurationNormalizer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.dto.ApiResponse;
import com.observability.dto.OtlpLogPayload;
import com.observability.dto.OtlpMetricPayload;
import com.observability.dto.OtlpTracePayload;
import com.observability.metrics.MetricDataStatus;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BoundedJsonAttributes;
import com.observability.metrics.MetricAggregationTemporality;
import com.observability.metrics.MetricCompatibilityGuard;
import com.observability.metrics.MetricIngestPort;
import com.observability.metrics.MetricIngestException;
import com.observability.metrics.MetricInstrument;
import com.observability.metrics.MetricObservation;
import com.observability.metrics.RagHitRateProjection;
import com.observability.model.LogEntity;
import com.observability.model.MetricsAgg;
import com.observability.model.SpanEntity;
import com.observability.repository.LogRepository;
import com.observability.repository.MetricsAggRepository;
import com.observability.repository.SpanRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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
import java.util.Set;

/**
 * OTLP JSON 解析�?�?解析 OTLP HTTP JSON �?分发�?Redis（热层）�?H2（温层）
 *
 * 职责:
 * - Metrics: 提取 histogram/sum/gauge dataPoints �?Redis 计数�?+ H2 INSERT
 * - Traces:  提取 spans �?H2 INSERT + Redis LPUSH recent trace
 * - Logs:    提取 logRecords �?H2 INSERT + Redis LPUSH recent log
 */
@Slf4j
public class LegacyPreProfileOtlpParserService {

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

    public LegacyPreProfileOtlpParserService(RedisMetricsService redisMetricsService,
                             MetricsAggRepository metricsAggRepository,
                             SpanRepository spanRepository,
                             LogRepository logRepository,
                             ObjectMapper objectMapper,
                             MetricIngestPort metricIngestPort,
                             BackendMetricCatalog metricCatalog,
                             MetricCompatibilityGuard metricCompatibilityGuard,
                             @Value("${obs.ingest.legacy-dual-write:false}") boolean legacyDualWrite) {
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
    }

    // ==================== Metrics 解析 ====================

    /**
     * 解析 OTLP Metrics JSON �?Redis 热层 + H2 温层
     *
     * @return 成功解析�?dataPoint 数量
     */
    public int parseMetrics(OtlpMetricPayload payload) {
        if (payload == null || payload.getResourceMetrics() == null) {
            log.warn("[OtlpParser] Empty metrics payload");
            return 0;
        }

        int parsed = countDataPoints(payload);
        if (parsed == 0) {
            return 0;
        }
        String serviceName = payload.extractServiceName();
        Instant now = Instant.now();

        // Phase 1 is authoritative. A failure aborts before Redis/metrics_agg are touched,
        // allowing the Collector to retry and rely on MetricFact fingerprint idempotency.
        Set<Object> rejectedGovernedPoints = ingestAuthoritativeMetrics(payload, now);

        // Phase 2 only preserves the old dashboard path. The durable claim prevents a
        // retried Collector export from incrementing legacy counters more than once.
        String batchFingerprint = metricBatchFingerprint(payload);
        if (!legacyDualWrite) {
            log.info("[OtlpParser] Legacy Redis/metrics_agg dual-write disabled, service={}", serviceName);
            return parsed;
        }
        if (!metricCompatibilityGuard.claim(batchFingerprint, now)) {
            log.info("[OtlpParser] Skipped duplicate legacy metric batch, service={}", serviceName);
            return parsed;
        }
        applyLegacyMetricSideEffects(payload, now, rejectedGovernedPoints);

        log.info("[OtlpParser] Parsed {} metric dataPoints, service={}", parsed, serviceName);
        return parsed;
    }

    private Set<Object> ingestAuthoritativeMetrics(OtlpMetricPayload payload, Instant now) {
        Set<Object> rejected = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var resourceMetric : payload.getResourceMetrics()) {
            if (resourceMetric.getScopeMetrics() == null) continue;
            for (var scopeMetric : resourceMetric.getScopeMetrics()) {
                if (scopeMetric.getMetrics() == null) continue;
                for (var metric : scopeMetric.getMetrics()) {
                    String metricName = metric.getName();
                    if (metric.getHistogram() != null && metric.getHistogram().getDataPoints() != null) {
                        for (var dp : metric.getHistogram().getDataPoints()) {
                            try {
                                double count = parseCount(dp.getCount());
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
                                            now);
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
                                        now);
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                rejectGovernedPoint(rejected, dp, metricName, rejectedPoint);
                            }
                        }
                    }
                    if (metric.getSum() != null && metric.getSum().getDataPoints() != null) {
                        for (var dp : metric.getSum().getDataPoints()) {
                            try {
                                ingestGovernedMetric(
                                        metricName, metric.getUnit(), dp.getAttributes(),
                                        dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                        dp.getValueAsDouble(), null, null, null, null, null,
                                        List.of(), List.of(), MetricInstrument.COUNTER,
                                        MetricAggregationTemporality.fromOtlp(
                                                metric.getSum().getAggregationTemporality(),
                                                MetricInstrument.COUNTER),
                                        now);
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                rejectGovernedPoint(rejected, dp, metricName, rejectedPoint);
                            }
                        }
                    }
                    if (metric.getGauge() != null && metric.getGauge().getDataPoints() != null) {
                        for (var dp : metric.getGauge().getDataPoints()) {
                            try {
                                ingestGovernedMetric(
                                        metricName, metric.getUnit(), dp.getAttributes(),
                                        dp.getStartTimeUnixNano(), dp.getTimeUnixNano(),
                                        dp.getValueAsDouble(), null, null, null, null, null,
                                        List.of(), List.of(), MetricInstrument.GAUGE,
                                        MetricAggregationTemporality.GAUGE, now);
                            } catch (MetricIngestException e) {
                                throw e;
                            } catch (RuntimeException rejectedPoint) {
                                rejectGovernedPoint(rejected, dp, metricName, rejectedPoint);
                            }
                        }
                    }
                }
            }
        }
        return rejected;
    }

    private void applyLegacyMetricSideEffects(
            OtlpMetricPayload payload, Instant now, Set<Object> rejectedGovernedPoints) {
        for (var resourceMetric : payload.getResourceMetrics()) {
            if (resourceMetric.getScopeMetrics() == null) continue;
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
                                saveMetric(metricName, dpTags, valueMs, "1m", now);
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
                                double value = dp.getValueAsDouble();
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
                                saveMetric(metricName, dpTags, value, "1m", now);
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
                                double value = dp.getValueAsDouble();
                                if (metricName.contains("session") && metricName.contains("active")) {
                                    redisMetricsService.setActiveSessions((long) value);
                                }
                                saveMetric(metricName, dpTags, value, "1m", now);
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

    private void rejectGovernedPoint(
            Set<Object> rejected, Object dataPoint, String metricName, RuntimeException cause) {
        rejected.add(dataPoint);
        log.warn("[OtlpParser] Dropped governed metric point metric={}, reasonType={}",
                metricName, cause.getClass().getSimpleName());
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

    private String metricBatchFingerprint(OtlpMetricPayload payload) {
        try {
            byte[] canonicalPayload = objectMapper.writeValueAsBytes(payload);
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonicalPayload));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new MetricIngestException("Metric export batch fingerprint failed", e);
        }
    }

    // ==================== Traces 解析 ====================

    /**
     * 解析 OTLP Traces JSON �?H2 温层 + Redis recent list
     *
     * @return 成功解析�?span 数量
     */
    public int parseTraces(OtlpTracePayload payload) {
        if (payload == null || payload.getResourceSpans() == null) {
            log.warn("[OtlpParser] Empty traces payload");
            return 0;
        }

        int parsed = 0;
        int saveFailures = 0;
        // 1) collect all spans in this OTLP export (one export usually carries a whole trace)
        List<SpanEntity> all = new ArrayList<>();
        Map<SpanEntity, String> svcOf = new IdentityHashMap<>();
        for (var resourceSpan : payload.getResourceSpans()) {
            if (resourceSpan.getScopeSpans() == null) continue;
            String serviceName = resourceSpan.getServiceName();
            for (var scopeSpan : resourceSpan.getScopeSpans()) {
                if (scopeSpan.getSpans() == null) continue;
                for (var span : scopeSpan.getSpans()) {
                    try {
                        SpanEntity entity = buildSpanEntity(span, serviceName);
                        all.add(entity);
                        svcOf.put(entity, serviceName);
                    } catch (Exception e) {
                        log.warn("[OtlpParser] Failed to build span traceId={}, spanId={}, errorType={}",
                                span.getTraceId(), span.getSpanId(), e.getClass().getSimpleName());
                    }
                }
            }
        }

        // 2) group by traceId; normalize degenerate durations BEFORE persisting.
        //    Upstream Core's OTel instrumentation occasionally reports ~1000x inflated
        //    durations (root=2373098ms / L0=1185064ms) while CLIENT spans (real HTTP
        //    calls) are correct. SpanDurationNormalizer recomputes inflated spans from
        //    their subtree's trustworthy CLIENT-span wall-clock envelope.
        Map<String, List<SpanEntity>> byTrace = new LinkedHashMap<>();
        for (SpanEntity e : all) {
            byTrace.computeIfAbsent(e.getTraceId(), k -> new ArrayList<>()).add(e);
        }
        for (var entry : byTrace.entrySet()) {
            List<SpanEntity> group = entry.getValue();
            SpanDurationNormalizer.normalize(group);
            for (SpanEntity e : group) {
                try {
                    if (e.getTraceId() != null && e.getSpanId() != null
                            && spanRepository.existsByTraceIdAndSpanId(e.getTraceId(), e.getSpanId())) {
                        continue;
                    }
                    spanRepository.save(e);
                    parsed++;

                    // push this trace into the recent list (Redis dedups)
                    pushRecentTrace(e.getTraceId(), svcOf.get(e), e.getOperationName());
                } catch (Exception ex) {
                    saveFailures++;
                    log.warn("[OtlpParser] Failed to save span traceId={}, spanId={}, errorType={}",
                            e.getTraceId(), e.getSpanId(), ex.getClass().getSimpleName());
                }
            }
        }

        log.info("[OtlpParser] Parsed {} spans", parsed);
        if (saveFailures > 0) {
            throw new IllegalStateException("Failed to persist " + saveFailures + " spans");
        }
        return parsed;
    }

    /**
     * Build a SpanEntity from an OTLP span (without persisting).
     * Parsing and unit conversion strictly follow the OTLP spec:
     * nanoToMillis = ns/1e6, durationMs = endMs - startMs.
     */
    private SpanEntity buildSpanEntity(OtlpTracePayload.Span span, String serviceName) {
        SpanEntity entity = new SpanEntity();
        entity.setTraceId(span.getTraceId());
        entity.setSpanId(span.getSpanId());
        entity.setParentSpanId(span.getParentSpanId());
        entity.setServiceName(serviceName);
        entity.setOperationName(span.getName());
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

        entity.setAttributes(buildAttributesJson(span.getAttributes(), span.getEvents()));
        return entity;
    }

    // ==================== Logs 解析 ====================

    /**
     * 解析 OTLP Logs JSON �?H2 温层 + Redis recent list
     *
     * @return 成功解析�?logRecord 数量
     */
    public int parseLogs(OtlpLogPayload payload) {
        if (payload == null || payload.getResourceLogs() == null) {
            log.warn("[OtlpParser] Empty logs payload");
            return 0;
        }

        int parsed = 0;
        String serviceName = payload.extractServiceName();

        for (var resourceLog : payload.getResourceLogs()) {
            if (resourceLog.getScopeLogs() == null) continue;

            for (var scopeLog : resourceLog.getScopeLogs()) {
                if (scopeLog.getLogRecords() == null) continue;

                for (var record : scopeLog.getLogRecords()) {
                    try {
                        LogEntity entity = new LogEntity();
                        entity.setTraceId(record.getTraceId());
                        entity.setSpanId(record.getSpanId());
                        entity.setLevel(record.getNormalizedLevel());
                        entity.setServiceName(resourceLog.getServiceName());
                        entity.setMessage(record.getMessage());
                        entity.setTimestamp(Instant.ofEpochMilli(
                                OtlpLogPayload.LogRecord.nanoToMillis(record.getTimeUnixNano())));
                        entity.setAttributes(boundedLogAttributes.serialize(record.getAttributes()));

                        logRepository.save(entity);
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
                            redisMetricsService.pushRecentLog(logJson);
                        } catch (JsonProcessingException e) {
                            log.debug("[OtlpParser] Failed to serialize log for Redis, errorType={}",
                                    e.getClass().getSimpleName());
                        }

                    } catch (Exception e) {
                        log.warn("[OtlpParser] Failed to process log record, errorType={}",
                                e.getClass().getSimpleName());
                    }
                }
            }
        }

        log.info("[OtlpParser] Parsed {} log records", parsed);
        return parsed;
    }

    // ==================== Helpers ====================

    private static final int MAX_SPAN_ATTR_CHARS = 4096;
    private static final int MAX_GRAPH_DEFINITION_CHARS = 8192;
    /** 与 Agent 治理通道对齐：ai.io.* 不能再用 4096 从头截，否则会裁掉末条 USER / 历史。 */
    private static final int MAX_GOVERNED_IO_CHARS = 32768;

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

    /**
     * 安全地将 span 属性序列化为 JSON 字符串。
     * 手写拼接会因未转义换行/控制字符产生非法 JSON，导致后端解析失败、
     * 自定义属性（ai.io.prompt / ai.token.* / model.name 等）全部丢失。
     * 改用 ObjectMapper 序列化保证输出为合法 JSON。
     */
    private String buildAttributesJson(List<OtlpMetricPayload.Attribute> attrs) {
        return buildAttributesJson(attrs, null);
    }

    private String buildAttributesJson(List<OtlpMetricPayload.Attribute> attrs,
                                       List<OtlpTracePayload.SpanEvent> events) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (attrs != null) {
            for (var a : attrs) {
                if (a.getKey() == null) continue;
                String v = a.getValue() != null ? a.getValue().getStringValue() : "";
                if (v == null) {
                    v = "";
                }
                int max = spanAttributeCharLimit(a.getKey());
                if (v.length() > max) {
                    v = v.substring(0, max) + "…[truncated]";
                }
                map.put(a.getKey(), v);
            }
        }
        if (events != null && !events.isEmpty()) {
            List<Map<String, String>> serialized = new ArrayList<>();
            for (OtlpTracePayload.SpanEvent event : events) {
                if (event == null || event.getName() == null || event.getName().isBlank()) {
                    continue;
                }
                Map<String, String> one = new LinkedHashMap<>();
                one.put("name", event.getName());
                if (event.getTimeUnixNano() != null) {
                    one.put("timeUnixNano", event.getTimeUnixNano());
                }
                serialized.add(one);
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

    private void saveMetric(String name, String tags, double value, String window, Instant ts) {
        try {
            MetricsAgg agg = new MetricsAgg(name, tags, value, window, ts);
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
            Instant fallbackNow) {
        Map<String, String> attributeMap = attributeMap(attributes);
        String metricId = resolveMetricId(metricName, attributeMap);
        if (isFirstTokenLatency(metricName)) {
            metricId = "RUN-004";
            metricName = "gen_ai.client.operation.time_to_first_chunk";
        }
        metricName = normalizeLegacyMetricName(metricName, metricId);
        if (metricId == null && !metricCatalog.governsCanonicalName(metricName)) {
            return;
        }
        MetricInstrument effectiveInstrument = "distribution_summary".equals(
                attributeMap.get("ai.metric.kind"))
                ? MetricInstrument.DISTRIBUTION_SUMMARY
                : instrument;
        BackendMetricCatalog.ResolvedMetric resolved = metricCatalog.resolveForIngest(
                metricName, metricId, effectiveInstrument, sourceUnit, attributeMap);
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
                windowEnd);
        try {
            metricIngestPort.ingest(observation);
        } catch (MetricIngestException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new MetricIngestException("Authoritative metric fact write failed", e);
        }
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
            Instant fallbackNow) {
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
                windowEnd);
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

    private String resolveMetricId(String metricName, Map<String, String> attributes) {
        String explicit = attributes.get("ai.metric.id");
        if (explicit != null && !explicit.isBlank()) {
            return explicit;
        }
        if ("llm.operation.duration".equals(metricName)) {
            return "RUN-005";
        }
        if ("llm.token.input".equals(metricName)) {
            return "RUN-011";
        }
        if ("llm.token.output".equals(metricName)) {
            return "RUN-012";
        }
        if ("gen_ai.client.operation.duration".equals(metricName)) {
            return "RUN-005";
        }
        if ("gen_ai.client.operation.time_to_first_chunk".equals(metricName)
                || isFirstTokenLatency(metricName)) {
            return "RUN-004";
        }
        if ("gen_ai.client.token.usage".equals(metricName)) {
            if ("output".equals(attributes.get("gen_ai.token.type"))) return "RUN-012";
            if ("input".equals(attributes.get("gen_ai.token.type"))) return "RUN-011";
        }
        return null;
    }

    /**
     * Keep compatibility aliases at the OTLP boundary only. Business producers
     * must emit governed canonical names; older llm.* meters are normalized here
     * before catalog validation and fact persistence.
     */
    private static String normalizeLegacyMetricName(String metricName, String metricId) {
        if ("RUN-005".equals(metricId) && "llm.operation.duration".equals(metricName)) {
            return "gen_ai.client.operation.duration";
        }
        if (("RUN-011".equals(metricId) || "RUN-012".equals(metricId))
                && ("llm.token.input".equals(metricName) || "llm.token.output".equals(metricName))) {
            return "gen_ai.client.token.usage";
        }
        return metricName;
    }

    private static boolean isFirstTokenLatency(String metricName) {
        if (metricName == null || metricName.isBlank()) {
            return false;
        }
        String normalized = metricName.toLowerCase();
        return normalized.contains("first_token")
                || normalized.contains("first.token")
                || normalized.contains("time_to_first_chunk")
                || normalized.contains("ttft");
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
