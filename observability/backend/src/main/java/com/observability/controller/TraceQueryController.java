package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.ProcessEvidenceVO;
import com.observability.dto.TraceDetailVO;
import com.observability.dto.TraceListVO;
import com.observability.process.ProcessEventReader;
import com.observability.service.TraceQueryService;
import com.observability.repository.SpanRepository;
import com.observability.model.SpanEntity;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.time.Clock;
import java.util.List;

/**
 * Trace 查询控制器
 *
 * GET /api/v1/traces          — Trace 列表
 * GET /api/v1/traces/{traceId} — Trace 详情（含 Span 树）
 *
 * <p>系统可见范围由服务端解析（{@link SystemScopeService}）后传给服务层：请求参数只能收窄、
 * 不能放宽（R-41 / I-14），与日志纵切面 {@code LogQueryController} 同一套语义。
 */
@RestController
@RequestMapping("/api/v1/traces")
public class TraceQueryController {

    /** 对象级授权被拒时的审计原因（审计白名单要求大写码形状）。 */
    static final String AUDIT_REASON_TRACE_OUT_OF_SCOPE = "TRACE_OUT_OF_SCOPE";

    /** typed Reader 审计失败或读取异常时的固定原因码。 */
    static final String SOURCE_STATUS_UNKNOWN = "SOURCE_STATUS_UNKNOWN";

    /** 404 的统一文案：越权与不存在必须逐字一致，不能在这里分出两种说法。 */
    static final String TRACE_NOT_FOUND_MESSAGE = "Trace not found";

    private final TraceQueryService traceQueryService;
    private final SpanRepository spanRepository;
    private final SystemScopeService systemScopeService;
    private final SecurityAuditService securityAuditService;
    private final ProcessEventReader processEventReader;
    private final Clock processRetentionClock;

    public TraceQueryController(TraceQueryService traceQueryService,
                                SpanRepository spanRepository,
                                SystemScopeService systemScopeService,
                                SecurityAuditService securityAuditService,
                                ProcessEventReader processEventReader,
                                @Qualifier("processRetentionClock") Clock processRetentionClock) {
        this.traceQueryService = traceQueryService;
        this.spanRepository = spanRepository;
        this.systemScopeService = systemScopeService;
        this.securityAuditService = securityAuditService;
        this.processEventReader = processEventReader;
        this.processRetentionClock = processRetentionClock;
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
     * @param systemKey  可选收窄键；只能把服务端授权集合往窄里收，越权请求直接 403（不查库）
     */
    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Map<String, Object>> listTraces(
            String from, String intent, String sessionId, String userId, String statusCode,
            String traceId, String agent, int limit, String page, String size,
            String systemKey, CurrentUserPrincipal principal) {
        return listTraces(from, intent, sessionId, userId, statusCode, traceId, agent,
                limit, page, size, systemKey, principal, null);
    }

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
            @RequestParam(required = false, defaultValue = "10") String size,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        SystemQueryScope scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_TRACE_READ,
                principal, httpRequest);
        try {
            Instant fromInstant = parseInstantOrNull(from);
            Map<String, Object> result = traceQueryService.listTracesPaginated(
                    fromInstant, intent, sessionId, userId, statusCode, traceId, agent,
                    limit, parseNonNegativeInt(page, 0), parseNonNegativeInt(size, 10),
                    scope);
            return com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result), scope);
        } catch (com.observability.security.ScopeRequestException | AccessDeniedException propagated) {
            throw propagated;
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to list traces: " + e.getMessage());
        }
    }

    /** Backwards-compatible overload for direct Java test callers. */
    public ApiResponse<Map<String, Object>> traceHealth() {
        return traceHealth(null, null);
    }

    /**
     * 链路数据源轻量探针。健康角标只需要确认 spans 存储可读，不能调用分页列表接口，
     * 否则会为一个探针执行全量 trace 计数并与列表首屏竞争连接/IO。
     */
    @GetMapping("/health")
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    public ApiResponse<Map<String, Object>> traceHealth(
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest httpRequest) {
        SystemQueryScope scope = null;
        if (principal != null) {
            var parsed = com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest);
            scope = com.observability.security.ScopedReadResponse.scope(
                    systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_TRACE_READ,
                    principal, httpRequest);
        }
        try {
            spanRepository.findAnySpanSince(Instant.now().minusSeconds(3600));
            ApiResponse<Map<String, Object>> response = ApiResponse.ok(Map.of("status", "UP"));
            return scope != null ? com.observability.security.ScopedReadResponse.withScope(response, scope) : response;
        } catch (Exception e) {
            return ApiResponse.error(503, "Trace storage unavailable: " + e.getMessage());
        }
    }

    /**
     * 获取 Trace 详情（含 Span 层级树）
     *
     * <p>★ 状态码是真的：本方法返回 {@link ResponseEntity}，不再只把码写进
     * {@code ApiResponse.code}（那样 HTTP 恒 200，「不存在 / 无权 / 内部错误」三者不可区分）。
     * <ul>
     *   <li>授权内 ⇒ 200；</li>
     *   <li>traceId 不存在 ⇒ 404；该 trace 不在调用者授权集合内 ⇒ <strong>同样 404、同一响应体</strong>，
     *       不给用 traceId 枚举「别人的链路是否存在」的机会（对象级授权按 404 而不是 403 呈现）；</li>
     *   <li>内部错误 ⇒ 500，与「取不到」可区分，排障不被 404 误导。</li>
     * </ul>
     * 「被拒的是哪个系统」只进审计（{@code deniedSystemKey} + {@code reason}），绝不进响应体。
     */
    @GetMapping("/{traceId}")
    @PreAuthorize("hasAuthority('OBS_TRACE_READ')")
    public ResponseEntity<ApiResponse<TraceDetailVO>> getTraceDetail(
            @PathVariable String traceId,
            @RequestParam(required = false, defaultValue = "false") boolean includeProcess,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            HttpServletRequest request) {
        TraceQueryService.TraceDetailAccess access;
        // Validate malformed systemKey / systemKeys parameters as HTTP 400 before object lookup (B06).
        var parsed = com.observability.security.SystemScopeRequestParser.parseGetRequest(request);
        // Fail closed if access revision service is unavailable (E03).
        long accessRev = systemScopeService.currentAccessRevision();
        long rollupRev = systemScopeService.currentRollupRevision();
        Set<String> visibleSystemKeys = systemScopeService.visibleSystemKeys(
                principal, com.observability.security.PermissionCodes.OBS_TRACE_READ);
        try {
            // Match list scope before projecting spans or reading process evidence.
            // A mixed trace can only be opened in an authorized multi-system view (B09).
            var scope = new SystemQueryScope(
                    parsed.legacySingleKey(),
                    parsed.requestedKeys(),
                    visibleSystemKeys,
                    parsed.kind().name(),
                    com.observability.security.PermissionCodes.OBS_TRACE_READ,
                    accessRev,
                    rollupRev,
                    null,
                    "a" + accessRev + ":r" + rollupRev);
            visibleSystemKeys = Set.copyOf(scope.readableSystemKeys());
            access = traceQueryService.findTraceDetailForRead(traceId, scope);
        } catch (AccessDeniedException denied) {
            // An explicitly disallowed system must not change the object denial response.
            String deniedKey = !parsed.requestedKeys().isEmpty()
                    ? parsed.requestedKeys().get(0)
                    : request.getParameter("systemKey");
            auditObjectScopeDenial(principal, request, traceId, deniedKey);
            return traceNotFound();
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .cacheControl(CacheControl.noStore())
                    .body(ApiResponse.error(500, "Failed to get trace detail: " + e.getMessage()));
        }
        if (access.isFound()) {
            if (includeProcess) {
                attachProcess(access.detail(), traceId, visibleSystemKeys, principal, request);
            }
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(ApiResponse.ok(access.detail()));
        }
        auditObjectScopeDenial(principal, request, traceId, access.deniedSystemKey());
        // 越权与不存在共用这一条出口：同 HTTP 状态、同 code、同文案 ⇒ 响应形态不可区分。
        return traceNotFound();
    }

    private ResponseEntity<ApiResponse<TraceDetailVO>> traceNotFound() {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.error(HttpStatus.NOT_FOUND.value(), TRACE_NOT_FOUND_MESSAGE));
    }

    /**
     * 只在用户明确打开选定 Trace 过程视图时读取过程内容。
     * 授权已在详情 ACL 通过后完成；Reader 使用同一授权集合再做一次 SQL 收窄。
     * 审计失败或读取异常时不返回过程内容，普通详情仍按受治理字段返回。
     */
    private void attachProcess(TraceDetailVO detail, String traceId, Set<String> visibleSystemKeys,
                               CurrentUserPrincipal principal, HttpServletRequest request) {
        try {
            ProcessEvidenceVO evidence = processEventReader.read(
                    traceId, visibleSystemKeys, Instant.now(processRetentionClock));
            detail.setProcessEvidence(auditProcessRead(principal, request, traceId)
                    ? evidence
                    : processEventReader.unavailable(SOURCE_STATUS_UNKNOWN));
        } catch (RuntimeException e) {
            detail.setProcessEvidence(processEventReader.unavailable(SOURCE_STATUS_UNKNOWN));
        }
    }

    private boolean auditProcessRead(CurrentUserPrincipal principal, HttpServletRequest request, String traceId) {
        if (principal == null || securityAuditService == null) {
            return false;
        }
        try {
            securityAuditService.record(principal, "PROCESS_READ", "TRACE", traceId,
                    "SUCCESS", Map.of(), request);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 对象级拒绝的审计（总体方案 §11 拒绝摘要）。
     *
     * <p>只在「trace 确实存在但在授权之外」时记一条：不存在没有可归因的被拒系统，
     * 若也写 {@code deniedSystemKey} 就等于替攻击者确认了 traceId 不存在以外的信息。
     */
    private void auditObjectScopeDenial(CurrentUserPrincipal principal, HttpServletRequest request,
                                        String traceId, String deniedSystemKey) {
        if (principal == null || deniedSystemKey == null || securityAuditService == null) {
            return;
        }
        try {
            Map<String, Object> details = new LinkedHashMap<>();
            // 两个键都在 SecurityAuditService 白名单内；键名新增会被静默丢弃，勿改。
            details.put("reason", AUDIT_REASON_TRACE_OUT_OF_SCOPE);
            details.put("deniedSystemKey", deniedSystemKey);
            securityAuditService.record(principal, "ACCESS_DENIED", "TRACE", traceId,
                    "DENIED", details, request);
        } catch (RuntimeException ignored) {
            // 审计是证据不是闸门：审计故障不得把 404 变成 500，更不得因此放行详情。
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
