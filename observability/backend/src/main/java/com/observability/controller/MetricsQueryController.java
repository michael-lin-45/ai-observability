package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.MetricBatchQueryRequest;
import com.observability.dto.TrendVO;
import com.observability.model.MetricsAgg;
import com.observability.metrics.MetricPoint;
import com.observability.metrics.MetricQuery;
import com.observability.metrics.MetricQueryResult;
import com.observability.metrics.BackendMetricCatalog;
import com.observability.metrics.BackendMetricCatalog.QueryWindow;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import com.observability.security.ScopeRequestException;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeRequestParser;
import com.observability.security.SystemScopeService;
import com.observability.service.MetricsQueryService;
import com.observability.service.SettingsService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 指标查询控制器
 *
 * GET  /api/v1/metrics/realtime    — 已退役 (410)
 * GET  /api/v1/metrics/history     — 历史指标（H2）
 * GET  /api/v1/metrics/trend       — 趋势指标
 * GET  /api/v1/metrics/query       — 受治理单指标查询
 * POST /api/v1/metrics/query/batch — 受治理批量指标查询
 * POST /api/v1/metrics/export      — 受治理指标导出（JSON / CSV）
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

    private final SystemScopeService systemScopeService;

    @Autowired
    public MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            @Value("${observability.metrics.cache.default-window-alignment:PT1M}")
            Duration defaultWindowAlignment,
            SystemScopeService systemScopeService,
            SettingsService settingsService) {
        this(metricsQueryService, metricCatalog, Clock.systemUTC(), defaultWindowAlignment,
                systemScopeService, settingsService.isDemoMetricWindow7dEnabled());
    }

    public MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Duration defaultWindowAlignment,
            SystemScopeService systemScopeService) {
        this(metricsQueryService, metricCatalog, Clock.systemUTC(), defaultWindowAlignment, systemScopeService);
    }

    MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Clock clock,
            Duration defaultWindowAlignment,
            SystemScopeService systemScopeService) {
        this(metricsQueryService, metricCatalog, clock, defaultWindowAlignment, systemScopeService, false);
    }

    MetricsQueryController(
            MetricsQueryService metricsQueryService,
            BackendMetricCatalog metricCatalog,
            Clock clock,
            Duration defaultWindowAlignment,
            SystemScopeService systemScopeService,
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

    @GetMapping("/realtime")
    public ResponseEntity<ApiResponse<Void>> getRealtime() {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(ApiResponse.error(410, "Deprecated. Use POST /api/v1/metrics/query/batch"));
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<List<MetricsAgg>> getHistory(Instant from, Instant to, String step,
                                                    String systemKey, CurrentUserPrincipal principal) {
        return getHistory(from, to, step, systemKey, principal, null);
    }

    @GetMapping("/history")
    public ApiResponse<List<MetricsAgg>> getHistory(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false, defaultValue = "5m") String step,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = httpRequest != null
                ? SystemScopeRequestParser.parseGetRequest(httpRequest)
                : SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        SystemQueryScope scope = resolveMetricsScope(parsed, principal, httpRequest);
        Instant now = clock.instant();
        Instant effectiveTo = to == null ? now : to;
        Instant effectiveFrom = from == null ? now.minusSeconds(3_600) : from;
        String effectiveStep = step == null || step.isBlank() ? "5m" : step;
        validateAuxiliaryWindow(effectiveFrom, effectiveTo, effectiveStep);
        var result = metricsQueryService.getHistoryResult(effectiveFrom, effectiveTo, effectiveStep, scope);
        var response = ScopedReadResponse.withScope(ApiResponse.ok(result.data()), scope);
        response.getMeta().put("source_states", result.sourceStates());
        response.getMeta().put("system_source_states", result.systemSourceStates());
        return response;
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<TrendVO> getTrend(int hours, String systemKey, CurrentUserPrincipal principal) {
        return getTrend(hours, systemKey, principal, null);
    }

    @GetMapping("/trend")
    public ApiResponse<TrendVO> getTrend(@RequestParam(defaultValue = "6") int hours,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = httpRequest != null
                ? SystemScopeRequestParser.parseGetRequest(httpRequest)
                : SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        SystemQueryScope scope = resolveMetricsScope(parsed, principal, httpRequest);
        if (hours < 1 || hours > MetricsQueryService.MAX_TREND_HOURS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid metric hours");
        }
        Instant effectiveTo = clock.instant();
        validateAuxiliaryWindow(effectiveTo.minusSeconds(hours * 3_600L), effectiveTo, "5m");
        var result = metricsQueryService.getTrendResult(hours, scope);
        var response = ScopedReadResponse.withScope(ApiResponse.ok(result.data()), scope);
        response.getMeta().put("source_states", result.sourceStates());
        response.getMeta().put("system_source_states", result.systemSourceStates());
        return response;
    }

    private void validateAuxiliaryWindow(Instant from, Instant to, String step) {
        try {
            metricCatalog.validateQueryWindow(from, to, step);
        } catch (IllegalArgumentException invalidWindow) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid metric range or step");
        }
    }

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

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<MetricQueryResult> queryGoverned(
            String metricId, String canonicalName, Instant from, Instant to, String step,
            Map<String, String> requestParameters, CurrentUserPrincipal principal) {
        return queryGoverned(metricId, canonicalName, from, to, step, requestParameters, principal, null);
    }

    @GetMapping("/query")
    public ApiResponse<MetricQueryResult> queryGoverned(
            @RequestParam String metricId,
            @RequestParam(required = false) String canonicalName,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "5m") String step,
            @RequestParam Map<String, String> requestParameters,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        SystemScopeRequestParser.ParsedScopeRequest parsed = httpRequest != null
                ? SystemScopeRequestParser.parseGetRequest(httpRequest)
                : SystemScopeRequestParser.parseLegacySingleKey(
                        requestParameters == null ? null : requestParameters.get("systemKey"));
        SystemQueryScope scope = resolveMetricsScope(parsed, principal, httpRequest);
        try {
            if (requestParameters != null && requestParameters.containsKey("displayWindow")) {
                throw new IllegalArgumentException("Display windows are supported only by the metric batch endpoint");
            }
            Instant effectiveTo = to == null ? alignedNow() : to;
            Instant effectiveFrom = from == null ? effectiveTo.minusSeconds(3_600) : from;
            Map<String, String> tags = new LinkedHashMap<>();
            if (requestParameters != null) {
                requestParameters.forEach((key, value) -> {
                    if (key.startsWith("tag.") && key.length() > 4) {
                        tags.put(key.substring(4), value);
                    }
                });
            }
            MetricQuery query = metricCatalog.governQuery(
                    metricId, canonicalName, effectiveFrom, effectiveTo, step, tags)
                    .withScope(scope);
            return withQueryMeta(ApiResponse.ok(metricsQueryService.queryGoverned(query)), scope);
        } catch (ScopeRequestException | AccessDeniedException propagated) {
            throw propagated;
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(400, "Invalid governed metric query");
        } catch (Exception e) {
            log.warn("[MetricsQuery] Governed query failed, errorType={}", e.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric");
        }
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Map<String, MetricQueryResult>> queryBatch(
            MetricBatchQueryRequest request, CurrentUserPrincipal principal) {
        return queryBatch(request, principal, null);
    }

    @PostMapping("/query/batch")
    public ApiResponse<Map<String, MetricQueryResult>> queryBatch(
            @RequestBody MetricBatchQueryRequest request,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        if (request == null) {
            throw new ScopeRequestException("INVALID_BATCH_REQUEST", "Metric batch request is missing");
        }
        // Strictly validate scope parameters BEFORE any downstream work or catalog/DB access (B05, B06).
        SystemScopeRequestParser.ParsedScopeRequest parsed = request.parseScope();
        SystemQueryScope scope = resolveMetricsScope(parsed, principal, httpRequest);
        try {
            Map<String, MetricQueryResult> results = executeBatch(request, scope);
            return withBatchMeta(ApiResponse.ok(results), scope);
        } catch (ScopeRequestException | AccessDeniedException propagated) {
            throw propagated;
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, "Invalid governed metric batch query");
        } catch (Exception exception) {
            log.warn("[MetricsQuery] Governed batch query failed errorType={}",
                    exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to fetch governed metric batch");
        }
    }

    /**
     * Governed metric export (JSON or CSV) with identical scope validation and zero DB queries on unauthorized keys (B05, B15).
     */
    @PostMapping("/export")
    public ResponseEntity<?> exportMetrics(
            @RequestBody MetricBatchQueryRequest request,
            @RequestParam(required = false) String format,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        if (request == null) {
            throw new ScopeRequestException("INVALID_EXPORT_REQUEST", "Metric export request is missing");
        }
        SystemScopeRequestParser.ParsedScopeRequest parsed = request.parseScope();
        SystemQueryScope scope = resolveMetricsScope(parsed, principal, httpRequest);
        String effectiveFormat = (format != null && !format.isBlank())
                ? format.trim()
                : (request.format() != null && !request.format().isBlank() ? request.format().trim() : "json");
        if (!"json".equalsIgnoreCase(effectiveFormat) && !"csv".equalsIgnoreCase(effectiveFormat)) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.error(400, "Unsupported export format; use json or csv"));
        }
        Map<String, MetricQueryResult> results;
        try {
            results = executeBatch(request, scope);
        } catch (ScopeRequestException | AccessDeniedException propagated) {
            throw propagated;
        } catch (IllegalArgumentException exception) {
            return ResponseEntity.badRequest()
                    .body(ApiResponse.error(400, "Invalid governed metric export query"));
        } catch (Exception exception) {
            log.warn("[MetricsQuery] Governed export failed errorType={}",
                    exception.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "Failed to export governed metrics"));
        }
        if ("csv".equalsIgnoreCase(effectiveFormat)) {
            String csv = renderCsvExport(results, scope);
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"metrics-export.csv\"")
                    .header("X-Obs-Applied-Systems", String.join(",", scope.readableSystemKeys()))
                    .header("X-Obs-Scope-Kind", scope.scopeKind())
                    .header("X-Obs-Scope-Revision", scope.effectiveScopeRevision())
                    .header("X-Obs-Query-Revision", scope.queryRevision())
                    .body(csv);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(withBatchMeta(ApiResponse.ok(results), scope));
    }

    private Map<String, MetricQueryResult> executeBatch(MetricBatchQueryRequest request, SystemQueryScope scope) {
        if (request.metricIds() == null) {
            throw new IllegalArgumentException("Metric batch request is missing metricIds");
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
        LinkedHashMap<String, MetricQuery> queries = new LinkedHashMap<>();
        for (String metricId : metricIds) {
            MetricQuery query = metricCatalog.governQuery(
                            metricId, null, effectiveFrom, effectiveTo, step, Map.of(), queryWindow)
                    .withScope(scope);
            queries.put(metricId, query);
        }
        return queryWindow == QueryWindow.DEMO_7D
                ? metricsQueryService.queryGovernedDemo7dBatch(queries)
                : metricsQueryService.queryGovernedBatch(queries);
    }

    private static String renderCsvExport(Map<String, MetricQueryResult> results, SystemQueryScope scope) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("# applied_systems=").append(String.join(",", scope.readableSystemKeys()))
                .append(" scope_kind=").append(scope.scopeKind())
                .append(" query_revision=").append(scope.queryRevision())
                .append('\n');
        sb.append("metric_id,canonical_name,row_type,system_key,timestamp,coverage,aggregated_value,partial_value,value,contributing_systems,reason,rule_version,status\n");
        for (Map.Entry<String, MetricQueryResult> entry : results.entrySet()) {
            MetricQueryResult r = entry.getValue();
            if (r == null) continue;
            String coverage = r.coverage() == null ? "" : r.coverage();
            String aggVal = ("FULL".equals(coverage) && r.aggregatedValue() != null)
                    ? String.valueOf(r.aggregatedValue()) : "";
            String partialVal = ("PARTIAL".equals(coverage) && r.partialValue() != null)
                    ? String.valueOf(r.partialValue()) : "";
            String contrib = r.contributingSystems() == null ? "" : String.join(";", r.contributingSystems());
            String reason = r.reason() == null ? "" : r.reason();
            String ruleVer = r.ruleVersion() == null ? "" : r.ruleVersion();
            String statusName = r.status() == null ? "" : r.status().name();

            // Governed SUMMARY row (aggregated_value is ALWAYS blank for non-FULL results — R7)
            sb.append(csvEscape(r.metricId())).append(',')
                    .append(csvEscape(r.canonicalName())).append(',')
                    .append("SUMMARY,")
                    .append(',')
                    .append(',')
                    .append(csvEscape(coverage)).append(',')
                    .append(csvEscape(aggVal)).append(',')
                    .append(csvEscape(partialVal)).append(',')
                    .append(csvEscape(aggVal)).append(',')
                    .append(csvEscape(contrib)).append(',')
                    .append(csvEscape(reason)).append(',')
                    .append(csvEscape(ruleVer)).append(',')
                    .append(csvEscape(statusName))
                    .append('\n');

            // Per-system breakdown rows (clearly labeled SYSTEM_BREAKDOWN; never populate aggregated_value)
            if (r.perSystemValues() != null && !r.perSystemValues().isEmpty()) {
                for (Map.Entry<String, com.observability.metrics.PerSystemMetricValue> sysEntry : r.perSystemValues().entrySet()) {
                    com.observability.metrics.PerSystemMetricValue pv = sysEntry.getValue();
                    String sysStatus = (pv != null && pv.status() != null) ? pv.status().name() : statusName;
                    String sysVal = (pv != null && pv.value() != null) ? String.valueOf(pv.value()) : "";
                    String sysReason = r.missingSystems() != null
                            ? r.missingSystems().getOrDefault(sysEntry.getKey(), "")
                            : "";
                    sb.append(csvEscape(r.metricId())).append(',')
                            .append(csvEscape(r.canonicalName())).append(',')
                            .append("SYSTEM_BREAKDOWN,")
                            .append(csvEscape(sysEntry.getKey())).append(',')
                            .append(',')
                            .append(csvEscape(coverage)).append(',')
                            .append(',')
                            .append(',')
                            .append(csvEscape(sysVal)).append(',')
                            .append(csvEscape(contrib)).append(',')
                            .append(csvEscape(sysReason)).append(',')
                            .append(csvEscape(ruleVer)).append(',')
                            .append(csvEscape(sysStatus))
                            .append('\n');
                }
            } else if (r.points() != null && !r.points().isEmpty()) {
                for (MetricPoint p : r.points()) {
                    sb.append(csvEscape(r.metricId())).append(',')
                            .append(csvEscape(r.canonicalName())).append(',')
                            .append("POINT,")
                            .append(csvEscape(p.systemKey() == null ? "" : p.systemKey())).append(',')
                            .append(csvEscape(p.timestamp() == null ? "" : p.timestamp().toString())).append(',')
                            .append(csvEscape(coverage)).append(',')
                            .append(',')
                            .append(',')
                            .append(p.value() == null ? "" : p.value()).append(',')
                            .append(csvEscape(contrib)).append(',')
                            .append(csvEscape(reason)).append(',')
                            .append(csvEscape(ruleVer)).append(',')
                            .append(csvEscape(statusName))
                            .append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static String csvEscape(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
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

    private SystemQueryScope resolveMetricsScope(
            SystemScopeRequestParser.ParsedScopeRequest parsed,
            CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        boolean dashboardSurface = httpRequest != null
                && ("dashboard".equalsIgnoreCase(httpRequest.getHeader("X-Obs-Page-Context"))
                || "dashboard".equalsIgnoreCase(httpRequest.getParameter("surface")));
        if (dashboardSurface) {
            return ScopedReadResponse.scopeForOperations(
                    systemScopeService,
                    parsed,
                    Set.of(PermissionCodes.OBS_DASHBOARD_READ, PermissionCodes.OBS_METRICS_READ),
                    principal,
                    httpRequest);
        }
        return ScopedReadResponse.scope(
                systemScopeService,
                parsed,
                PermissionCodes.OBS_METRICS_READ,
                principal,
                httpRequest);
    }

    private ApiResponse<MetricQueryResult> withQueryMeta(
            ApiResponse<MetricQueryResult> response,
            SystemQueryScope scope) {
        response.setMeta(baseMeta(scope));
        return response;
    }

    private ApiResponse<Map<String, MetricQueryResult>> withBatchMeta(
            ApiResponse<Map<String, MetricQueryResult>> response,
            SystemQueryScope scope) {
        response.setMeta(baseMeta(scope));
        return response;
    }

    private Map<String, Object> baseMeta(SystemQueryScope scope) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("applied_systems", scope.readableSystemKeys());
        meta.put("scope_kind", scope.scopeKind());
        meta.put("scope_revision", scope.effectiveScopeRevision());
        meta.put("access_revision", scope.accessRevision());
        meta.put("rollup_revision", scope.rollupRevision());
        meta.put("query_revision", scope.queryRevision());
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
