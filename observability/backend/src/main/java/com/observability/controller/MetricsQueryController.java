package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.dto.RealtimeMetricsVO;
import com.observability.dto.TrendVO;
import com.observability.model.MetricsAgg;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.service.MetricsQueryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

/**
 * 指标查询控制器
 *
 * GET /api/v1/metrics/realtime — 实时指标（Redis）
 * GET /api/v1/metrics/history — 历史指标（H2）
 */
@RestController
@RequestMapping("/api/v1/metrics")
@Slf4j
@PreAuthorize("hasAuthority('OBS_METRICS_READ')")
public class MetricsQueryController {

    private final MetricsQueryService metricsQueryService;
    private final BackendMetricCatalog metricCatalog;
    private final Clock clock;
    private final Duration defaultWindowAlignment;

    @Autowired(required = false)
    private com.observability.ingest.SystemDirectory systemDirectory;

    @Autowired(required = false)
    private com.observability.metrics.catalog.SemanticMappingRepository mappingRepository;

    @Autowired
    public MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            @Value("${observability.metrics.cache.default-window-alignment:PT1M}")
            Duration defaultWindowAlignment) {
        this(metricsQueryService, metricCatalog, Clock.systemUTC(), defaultWindowAlignment);
    }

    MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Clock clock,
            Duration defaultWindowAlignment) {
        this.metricsQueryService = metricsQueryService;
        this.metricCatalog = metricCatalog;
        this.clock = clock;
        if (defaultWindowAlignment == null
                || defaultWindowAlignment.isZero()
                || defaultWindowAlignment.isNegative()) {
            throw new IllegalArgumentException("defaultWindowAlignment must be positive");
        }
        this.defaultWindowAlignment = defaultWindowAlignment;
    }

    /**
     * 遗产实时指标口已退役。前台只走 /metrics/query/batch。
     */
    @GetMapping("/realtime")
    public ResponseEntity<ApiResponse<Void>> getRealtime() {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(ApiResponse.error(410, "Deprecated. Use POST /api/v1/metrics/query/batch"));
    }

    /**
     * 获取历史指标（H2 温层）
     *
     * @param from 开始时间 ISO 8601
     * @param to   结束时间 ISO 8601
     * @param step 聚合窗口（1m/5m/15m/1h）
     */
    @GetMapping("/history")
    public ApiResponse<List<MetricsAgg>> getHistory(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false, defaultValue = "5m") String step) {
        try {
            List<MetricsAgg> history = metricsQueryService.getHistory(from, to, step);
            return ApiResponse.ok(history);
        } catch (Exception e) {
            log.warn("[MetricsQuery] History query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch metrics history");
        }
    }

    /**
     * 请求 & Token 趋势（最近 hours 小时，按 30 分钟分桶）
     */
    @GetMapping("/trend")
    public ApiResponse<TrendVO> getTrend(@RequestParam(defaultValue = "6") int hours) {
        try {
            return ApiResponse.ok(metricsQueryService.getTrend(hours));
        } catch (Exception e) {
            log.warn("[MetricsQuery] Trend query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch trend");
        }
    }

    /**
     * 指标字典（支撑「指标全景」页：字典检索与覆盖治理）。
     *
     * @param includeLow 是否包含 LOW 优先级灰标指标；默认 false（仅 STANDARD=89 项）
     * @param dimension  可选 D1-D7 过滤
     * @param envelope   是否返回带目录版本和源文件 SHA 的信封；默认保持历史数组响应
     */
    @GetMapping("/catalog")
    public ApiResponse<?> getCatalog(
            @RequestParam(defaultValue = "false") boolean includeLow,
            @RequestParam(required = false) String dimension,
            @RequestParam(defaultValue = "false") boolean envelope) {
        try {
            List<BackendMetricCatalog.MetricCatalogEntry> entries = metricCatalog.listCatalog();
            if (!includeLow) {
                entries = entries.stream()
                        .filter(entry -> entry.implementationPriority()
                                == BackendMetricCatalog.ImplementationPriority.STANDARD)
                        .toList();
            }
            if (dimension != null && !dimension.isBlank()) {
                entries = entries.stream()
                        .filter(entry -> dimension.equals(entry.dimension()))
                        .toList();
            }
            if (envelope) {
                return ApiResponse.ok(new BackendMetricCatalog.MetricCatalogEnvelope(
                        metricCatalog.catalogVersion(), metricCatalog.sourceSha256(),
                        metricCatalog.contentSha256(), entries));
            }
            return ApiResponse.ok(entries);
        } catch (Exception e) {
            log.warn("[MetricsQuery] Catalog query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch metric catalog");
        }
    }

    /**
     * Catalog-driven query endpoint. Optional dimensions use {@code tag.<name>=<value>}.
     * PromQL is intentionally not exposed to the browser.
     */
    @GetMapping("/query")
    public ApiResponse<MetricQueryResult> queryGoverned(
            @RequestParam String metricId,
            @RequestParam(required = false) String canonicalName,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "5m") String step,
            @RequestParam Map<String, String> requestParameters) {
        try {
            Instant effectiveTo = to == null ? alignedNow() : to;
            Instant effectiveFrom = from == null ? effectiveTo.minusSeconds(3_600) : from;
            Map<String, String> tags = new LinkedHashMap<>();
            requestParameters.forEach((key, value) -> {
                if (key.startsWith("tag.") && key.length() > 4) {
                    tags.put(key.substring(4), value);
                }
            });
            MetricQuery query = metricCatalog.governQuery(
                    metricId, canonicalName, effectiveFrom, effectiveTo, step, tags);
            String systemKey = requestParameters.get("systemKey");
            if (systemKey != null && !systemKey.isBlank()) {
                if (systemDirectory != null && !systemDirectory.isKnownSystemKey(systemKey)) {
                    return ApiResponse.error(400, "Unknown systemKey");
                }
                query = query.withSystemKey(systemKey);
            }
            ApiResponse<MetricQueryResult> response = ApiResponse.ok(metricsQueryService.queryGoverned(query));
            if (mappingRepository != null) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("catalog_version", metricCatalog.catalogVersion());
                meta.put("semantic_mapping_version", mappingRepository.semanticMappingVersion());
                response.setMeta(meta);
            }
            return response;
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(400, "Invalid governed metric query");
        } catch (Exception e) {
            log.warn("[MetricsQuery] Governed query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric");
        }
    }

    /**
     * Stable-ID batch query. Invalid envelopes fail as one request; source failures remain per item.
     */
    @PostMapping("/query/batch")
    public ApiResponse<Map<String, MetricQueryResult>> queryBatch(
            @RequestBody MetricBatchQueryRequest request) {
        try {
            if (request == null || request.metricIds() == null) {
                throw new IllegalArgumentException("Metric batch request is missing");
            }
            LinkedHashSet<String> metricIds = new LinkedHashSet<>();
            for (String metricId : request.metricIds()) {
                if (metricId == null || metricId.isBlank()) {
                    throw new IllegalArgumentException("Metric batch ID is invalid");
                }
                metricIds.add(metricId.trim());
            }
            if (metricIds.isEmpty() || metricIds.size() > metricCatalog.listCatalog().size()) {
                throw new IllegalArgumentException("Metric batch must contain 1 to catalog-size unique IDs");
            }
            Instant effectiveTo = request.to() == null ? alignedNow() : request.to();
            Instant effectiveFrom = request.from() == null
                    ? effectiveTo.minusSeconds(3_600)
                    : request.from();
            String step = request.step() == null || request.step().isBlank()
                    ? "5m"
                    : request.step();
            if (effectiveFrom.isAfter(effectiveTo)
                    || Duration.between(effectiveFrom, effectiveTo).compareTo(Duration.ofHours(24)) > 0
                    || !"5m".equals(step)) {
                throw new IllegalArgumentException("Metric batch range or step is invalid");
            }
            LinkedHashMap<String, MetricQuery> queries = new LinkedHashMap<>();
            for (String metricId : metricIds) {
                queries.put(metricId, metricCatalog.governQuery(
                        metricId, null, effectiveFrom, effectiveTo, step, Map.of()));
            }
            return ApiResponse.ok(metricsQueryService.queryGovernedBatch(queries));
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, "Invalid governed metric batch query");
        } catch (Exception exception) {
            log.warn("[MetricsQuery] Governed batch query failed errorType={}",
                    exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric batch");
        }
    }

    private Instant alignedNow() {
        long alignmentMillis = defaultWindowAlignment.toMillis();
        if (alignmentMillis <= 0) {
            return clock.instant();
        }
        long nowMillis = clock.instant().toEpochMilli();
        return Instant.ofEpochMilli(Math.floorDiv(nowMillis, alignmentMillis) * alignmentMillis);
    }
}
