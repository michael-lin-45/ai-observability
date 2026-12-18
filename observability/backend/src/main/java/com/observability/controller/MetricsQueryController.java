package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.dto.RealtimeMetricsVO;
import com.observability.dto.TrendVO;
import com.observability.model.MetricsAgg;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BackendMetricCatalog.QueryWindow;
import com.observability.service.MetricsQueryService;
import com.observability.service.SettingsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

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
    private final boolean demoMetricWindow7dEnabled;

    @Autowired(required = false)
    private com.observability.ingest.SystemDirectory systemDirectory;

    @Autowired(required = false)
    private com.observability.metrics.catalog.SemanticMappingRepository mappingRepository;

    private final com.observability.security.SystemScopeService systemScopeService;

    @Autowired
    public MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            @Value("${observability.metrics.cache.default-window-alignment:PT1M}")
            Duration defaultWindowAlignment,
            com.observability.security.SystemScopeService systemScopeService,
            SettingsService settingsService) {
        this(metricsQueryService, metricCatalog, Clock.systemUTC(), defaultWindowAlignment,
                systemScopeService, settingsService.isDemoMetricWindow7dEnabled());
    }

    public MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Duration defaultWindowAlignment,
            com.observability.security.SystemScopeService systemScopeService) {
        this(metricsQueryService, metricCatalog, Clock.systemUTC(), defaultWindowAlignment, systemScopeService);
    }

    MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Clock clock,
            Duration defaultWindowAlignment,
            com.observability.security.SystemScopeService systemScopeService) {
        this(metricsQueryService, metricCatalog, clock, defaultWindowAlignment, systemScopeService, false);
    }

    MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Clock clock,
            Duration defaultWindowAlignment,
            com.observability.security.SystemScopeService systemScopeService,
            boolean demoMetricWindow7dEnabled) {
        this.demoMetricWindow7dEnabled = demoMetricWindow7dEnabled;
        this.metricsQueryService = metricsQueryService;
        this.metricCatalog = metricCatalog;
        this.clock = clock;
        this.systemScopeService = systemScopeService;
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
     * @param step 受治理聚合窗口（5m、1h、1d）
     */
    @GetMapping("/history")
    public ApiResponse<List<MetricsAgg>> getHistory(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false, defaultValue = "5m") String step,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        Instant now = clock.instant();
        Instant effectiveTo = to == null ? now : to;
        Instant effectiveFrom = from == null ? now.minusSeconds(3_600) : from;
        String effectiveStep = step == null || step.isBlank() ? "5m" : step;
        validateAuxiliaryWindow(effectiveFrom, effectiveTo, effectiveStep);
        var result=metricsQueryService.getHistoryResult(effectiveFrom,effectiveTo,effectiveStep,scope);
        var response=com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result.data()),scope);
        response.getMeta().put("source_states",result.sourceStates());response.getMeta().put("system_source_states",result.systemSourceStates());
        return response;
    }

    /**
     * 请求 & Token 趋势（最近 hours 小时，按 30 分钟分桶）
     */
    @GetMapping("/trend")
    public ApiResponse<TrendVO> getTrend(@RequestParam(defaultValue = "6") int hours,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        if (hours < 1 || hours > MetricsQueryService.MAX_TREND_HOURS) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid metric hours");
        Instant effectiveTo = clock.instant();
        validateAuxiliaryWindow(effectiveTo.minusSeconds(hours * 3_600L), effectiveTo, "5m");
        var result=metricsQueryService.getTrendResult(hours,scope);
        var response=com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result.data()),scope);
        response.getMeta().put("source_states",result.sourceStates());response.getMeta().put("system_source_states",result.systemSourceStates());
        return response;
    }

    private void validateAuxiliaryWindow(Instant from, Instant to, String step) {
        try {
            metricCatalog.validateQueryWindow(from, to, step);
        } catch (IllegalArgumentException invalidWindow) {
            // Only admission errors are client errors. Source/store failures remain server errors.
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid metric range or step");
        }
    }

    /**
     * 指标字典（支撑「指标全景」页：字典检索与覆盖治理）。
     *
     * @param includeLow 是否包含 LOW 优先级灰标指标；默认 false（仅 STANDARD）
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
     *
     * <p>The readable system range is resolved server-side from the caller's grants. An omitted
     * {@code systemKey} means "the whole authorized range" and never "every system"; an explicit key
     * only narrows that range, and a key outside it is refused (ruling R-41, invariant I-14). The
     * range that was actually applied is echoed as {@code applied_systems}, and every point carries
     * its own {@code system_key}.</p>
     */
    @GetMapping("/query")
    public ApiResponse<MetricQueryResult> queryGoverned(
            @RequestParam String metricId,
            @RequestParam(required = false) String canonicalName,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "5m") String step,
            @RequestParam Map<String, String> requestParameters,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal) {
        try {
            String systemKey=requestParameters.get("systemKey");
            List<String> readable=authorizedSystems(systemKey,principal);
            if (requestParameters.containsKey("displayWindow")) {
                throw new IllegalArgumentException("Display windows are supported only by the metric batch endpoint");
            }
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

            if (systemKey != null && !systemKey.isBlank()) {
                query = query.withSystemKey(systemKey.trim());
            }
            query = query.withGrantedSystemKeys(readable);
            return withQueryMeta(ApiResponse.ok(metricsQueryService.queryGoverned(query)), readable);
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            // Keep the 403 mapping: the generic handler below would turn an authorization failure
            // into a 200 response body (same contract as the log read path).
            throw denied;
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(400, "Invalid governed metric query");
        } catch (Exception e) {
            log.warn("[MetricsQuery] Governed query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric");
        }
    }

    /**
     * Stable-ID batch query. Invalid envelopes fail as one request; source failures remain per item.
     * The authorized range is attached to every item, and an account without any grant gets empty
     * results without a single source query.
     */
    @PostMapping("/query/batch")
    public ApiResponse<Map<String, MetricQueryResult>> queryBatch(
            @RequestBody MetricBatchQueryRequest request,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal) {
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
            QueryWindow queryWindow = batchQueryWindow(request.displayWindow());
            metricCatalog.validateQueryWindow(effectiveFrom, effectiveTo, step, queryWindow);
            List<String> readable = authorizedSystems(request.systemKey(), principal);
            LinkedHashMap<String, MetricQuery> queries = new LinkedHashMap<>();
            for (String metricId : metricIds) {
                MetricQuery query = metricCatalog.governQuery(
                                metricId, null, effectiveFrom, effectiveTo, step, Map.of(), queryWindow)
                        .withGrantedSystemKeys(readable);
                if (request.systemKey() != null && !request.systemKey().isBlank()) {
                    query = query.withSystemKey(request.systemKey().trim());
                }
                queries.put(metricId, query);
            }
            Map<String, MetricQueryResult> results = queryWindow == QueryWindow.DEMO_7D
                    ? metricsQueryService.queryGovernedDemo7dBatch(queries)
                    : metricsQueryService.queryGovernedBatch(queries);
            return withBatchMeta(ApiResponse.ok(results), readable);
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            throw denied;
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, "Invalid governed metric batch query");
        } catch (Exception exception) {
            log.warn("[MetricsQuery] Governed batch query failed errorType={}",
                    exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric batch");
        }
    }

    private QueryWindow batchQueryWindow(String displayWindow) {
        if (displayWindow == null) {
            return QueryWindow.STANDARD;
        }
        if (demoMetricWindow7dEnabled && QueryWindow.DEMO_7D.name().equals(displayWindow)) {
            return QueryWindow.DEMO_7D;
        }
        throw new IllegalArgumentException("Metric batch display window is invalid or disabled");
    }

    /**
     * The range this caller may read, resolved from the server-side grants: an omitted key keeps the
     * whole range, an explicit key narrows it, a key outside it is refused, and no grant at all
     * resolves to the empty range instead of "every system".
     */
    private List<String> authorizedSystems(
            String requestedSystemKey,
            com.observability.security.CurrentUserPrincipal principal) {
        return systemScopeService.requireReadableSystems(requestedSystemKey, principal);
    }

    private ApiResponse<MetricQueryResult> withQueryMeta(
            ApiResponse<MetricQueryResult> response,
            List<String> appliedSystems) {
        Map<String, Object> meta = baseMeta(appliedSystems);
        response.setMeta(meta);
        return response;
    }

    private ApiResponse<Map<String, MetricQueryResult>> withBatchMeta(
            ApiResponse<Map<String, MetricQueryResult>> response,
            List<String> appliedSystems) {
        response.setMeta(baseMeta(appliedSystems));
        return response;
    }

    /**
     * {@code applied_systems} is always echoed - the caller must be able to tell which range produced
     * a cross-system curve (R-41). The mapping versions stay where they were published.
     */
    private Map<String, Object> baseMeta(List<String> appliedSystems) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("applied_systems", appliedSystems);
        meta.put("scope_kind", "AUTHORIZED_SET");
        if (mappingRepository != null) {
            meta.put("catalog_version", metricCatalog.catalogVersion());
            meta.put("semantic_mapping_version", mappingRepository.semanticMappingVersion());
        }
        return meta;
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
