package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.service.TraceQueryService;
import com.observability.repository.SpanRepository;
import com.observability.model.SpanEntity;
import org.springframework.data.domain.PageRequest;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.util.List;

/**
 * Trace 查询控制器
 *
 * GET /api/v1/traces          — Trace 列表
 * GET /api/v1/traces/{traceId} — Trace 详情（含 Span 树）
 */
@RestController
@RequestMapping("/api/v1/traces")
public class TraceQueryController {

    private final TraceQueryService traceQueryService;
    private final SpanRepository spanRepository;

    public TraceQueryController(TraceQueryService traceQueryService, SpanRepository spanRepository) {
        this.traceQueryService = traceQueryService;
        this.spanRepository = spanRepository;
    }

    /**
     * 查询 Trace 列表（**全表静态分页**）
     *
     * <p>★ 0915 裁决：24h 周期只对「指标（metrics）」有效；trace / session 都是**静态记录**
     * ⇒ 本接口 {@code from} 缺省时**不限时间**（全表），分页按 {@code size} 固定条数由后端
     * 返回、可一路翻到表尾；{@code totalElements} 是**全表业务 trace 总数**，前端"下一条"
     * 因此能跨页即时取到下一行，不会中途卡住或空白。只有显式传 {@code from} 才做区间过滤。
     * 注：本接口**只有 from、没有 to**（区间上界恒为「现在」）。
     *
     * @param from       开始时间 ISO 8601（可选；缺省不限时间 = 全表静态分页）
     * @param intent     意图筛选（可选，命中则走内存收集路径）
     * @param sessionId  会话ID筛选（可选）
     * @param userId     用户ID筛选（可选）
     * @param statusCode 状态码筛选（可选，OK/ERROR）
     * @param traceId    traceId 精确/前缀查询（可选，32 位完整值优先）
     * @param agent      Agent/执行链筛选（可选）
     * @param limit      候选池规模（默认 50；仅内存收集路径使用，无筛选走 SQL 快路径忽略）
     * @param size       每页条数（默认 10，上限 200）
     * @param page       页码（0 基，**默认 0**；传 1 会跳过整页 ⇒ 得空 content 但 totalElements 非 0）
     */
    @GetMapping
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    public ApiResponse<Map<String, Object>> listTraces(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String intent,
            @RequestParam(required = false) String sessionId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String statusCode,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) String agent,
            @RequestParam(required = false, defaultValue = "50") int limit,
            @RequestParam(required = false, defaultValue = "0") String page,
            @RequestParam(required = false, defaultValue = "10") String size) {
        try {
            Instant fromInstant = parseInstantOrNull(from);
            Map<String, Object> result = traceQueryService.listTracesPaginated(
                    fromInstant, intent, sessionId, userId, statusCode, traceId, agent,
                    limit, parseNonNegativeInt(page, 0), parseNonNegativeInt(size, 10));
            return ApiResponse.ok(result);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to list traces: " + e.getMessage());
        }
    }

    /**
     * 链路数据源轻量探针。健康角标只需要确认 spans 存储可读，不能调用分页列表接口，
     * 否则会为一个探针执行全量 trace 计数并与列表首屏竞争连接/IO。
     */
    @GetMapping("/health")
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    public ApiResponse<Map<String, Object>> traceHealth() {
        try {
            spanRepository.findAnySpanSince(Instant.now().minusSeconds(3600));
            return ApiResponse.ok(Map.of("status", "UP"));
        } catch (Exception e) {
            return ApiResponse.error(503, "Trace storage unavailable: " + e.getMessage());
        }
    }

    /**
     * 获取 Trace 详情（含 Span 层级树）
     */
    @GetMapping("/{traceId}")
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    public ApiResponse<TraceDetailVO> getTraceDetail(@PathVariable String traceId) {
        try {
            TraceDetailVO detail = traceQueryService.getTraceDetail(traceId);
            return ApiResponse.ok(detail);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to get trace detail: " + e.getMessage());
        }
    }

    // === DEBUG: Span statistics ===
    @GetMapping("/debug/span-stats")
    @PreAuthorize("hasAuthority('OBS_ADMIN_DIAGNOSTICS')")
    public ApiResponse<Map<String, Object>> debugSpanStats() {
        Map<String, Object> result = new LinkedHashMap<>();
        try {
            long total = spanRepository.count();
            result.put("totalSpans", total);

            // Root spans
            var rootSpans = spanRepository.findRootSpansByTimeRange(
                Instant.now().minusSeconds(7 * 86400), PageRequest.of(0, 100));
            result.put("rootSpansIn7d", rootSpans.getTotalElements());
            result.put("rootSpansFetched", rootSpans.getContent().size());

            // Show first 20 root spans with details
            List<Map<String, Object>> samples = new ArrayList<>();
            for (var s : rootSpans.getContent()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("traceId", s.getTraceId());
                m.put("spanId", s.getSpanId());
                m.put("opName", s.getOperationName());
                m.put("kind", s.getKind());
                m.put("startTime", s.getStartTime() != null ? s.getStartTime().toString() : null);
                m.put("parentSpanId", s.getParentSpanId());
                m.put("statusCode", s.getStatusCode());
                m.put("serviceName", s.getServiceName());
                m.put("attributeChars", s.getAttributes() == null ? 0 : s.getAttributes().length());
                samples.add(m);
            }
            result.put("rootSpanSamples", samples);

            // Operation name distribution
            var opNames = spanRepository.findDistinctOperationNames();
            result.put("distinctOpNames", opNames);

        } catch (Exception e) {
            result.put("error", e.getMessage());
            result.put("stackTrace", Arrays.toString(e.getStackTrace()));
        }
        return ApiResponse.ok(result);
    }

    private Instant parseInstantOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Instant.parse(value);
        } catch (Exception e) {
            return null;
        }
    }

    static int parseNonNegativeInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            int value = Integer.parseInt(raw.trim());
            return value < 0 ? fallback : value;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

}
