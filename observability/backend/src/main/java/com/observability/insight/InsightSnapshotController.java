package com.observability.insight;

import com.observability.dto.ApiResponse;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 洞察 v2 只读快照接口（设计 39 §4.1；B1-R03 范围贯穿）。
 *
 * | 方法 | 路径 | 说明 |
 * |---|---|---|
 * | GET  | `/api/v1/ai/insights/v2/overview?range=6h` | 快照信封 + 96 项覆盖 + 就绪摘要 + Top 候选 + Tab 汇总 |
 * | GET  | `/api/v1/ai/insights/v2/tabs/{tabKey}?range=6h` | 同一快照下的单 Tab 切片 |
 * | POST | `/api/v1/ai/insights/v2/refresh?range=6h`   | 只重算只读快照，不写任何业务数据 |
 * | POST | `/api/v1/ai/insights/v2/audit`              | 追加一条**人工处置留痕**（确认/驳回/已处理/下钻），不执行任何动作 |
 * | GET  | `/api/v1/ai/insights/v2/audit?findingId=x`  | 单条命中的留痕时间线与处理时长 |
 * | GET  | `/api/v1/ai/insights/v2/audit/recent`       | 最近操作留痕（运维视图） |
 *
 * ★ v1 接口（`/insights`、`/accuracy-report` 等）保留给现有调用方；
 *   页面完成逐 Tab 对账后再停止调用（设计 §4.1 明确要求）。
 * ★ 读接口（overview/tabs）**只读**；唯一会落库的是 `audit`，且只落审计表，
 *   不改动任何被观测数据（设计 §6 第 4 步）。
 *
 * ★ B1-R03：查询范围一律服务端解析 —— `systemKey` 参数与登录身份只允许**收窄**
 *   授权集合，绝不允许扩到未授权系统。范围上下文（applied 集合/指纹/授权版本）
 *   在 try 块外解析：零 scope 抛 {@link AccessDeniedException} 穿透到
 *   ExceptionTranslationFilter → 403 + 安全审计，绝不落入泛型 catch 被吞成 500。
 *   猜他域 snapshotId / 越权留痕与「不存在」同形 404（{@link InsightObjectNotFoundException}）。
 */
@RestController
@RequestMapping("/api/v1/ai/insights/v2")
@Slf4j
public class InsightSnapshotController {

    private final InsightSnapshotService snapshots;
    private final InsightRuleRegistry rules;
    private final InsightAuditService audit;
    private final SystemScopeService systemScopeService;

    public InsightSnapshotController(InsightSnapshotService snapshots,
                                    InsightRuleRegistry rules,
                                    InsightAuditService audit,
                                    SystemScopeService systemScopeService) {
        this.snapshots = snapshots;
        this.rules = rules;
        this.audit = audit;
        this.systemScopeService = systemScopeService;
    }

    /** 服务端真值范围：多系统 + 操作码 + 授权全集修订号（撤权/扩授后旧快照结构性失效）。 */
    private InsightScopeContext scopeContext(String systemKey,
                                             String permissionCode,
                                             CurrentUserPrincipal principal,
                                             jakarta.servlet.http.HttpServletRequest httpRequest) {
        return InsightScopeContext.resolve(systemScopeService, systemKey, permissionCode, principal, httpRequest);
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range,
            @RequestParam(name = "systemKey", required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = scopeContext(
                systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal, httpRequest);
        try {
            return ApiResponse.ok(snapshots.build(range, scope).toMap());
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] overview failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to build insight snapshot");
        }
    }

    @GetMapping("/tabs/{tabKey}")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> tab(
            @PathVariable String tabKey,
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range,
            @RequestParam(name = "snapshotId", required = false) String snapshotId,
            @RequestParam(name = "systemKey", required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = scopeContext(
                systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal, httpRequest);
        try {
            Map<String, Object> slice = snapshots.tab(range, tabKey, snapshotId, scope);
            boolean canReadTrace = principal != null
                    && systemScopeService.visibleSystemKeys(principal, com.observability.security.PermissionCodes.OBS_TRACE_READ)
                            .containsAll(scope.appliedSystems());
            if (!canReadTrace && slice.get("observations") instanceof Map<?, ?> observations
                    && observations.containsKey("failureTraces")) {
                // Snapshot contents are cached by system scope. Filter only this response.
                Map<?, ?> visible = new LinkedHashMap<>(observations);
                visible.remove("failureTraces");
                Map<String, Object> response = new LinkedHashMap<>(slice);
                response.put("observations", visible);
                return ApiResponse.ok(response);
            }
            return ApiResponse.ok(slice);
        } catch (InsightObjectNotFoundException exception) {
            // 他域/撤权后不可见的 snapshotId：与「不存在」同形 404
            return ApiResponse.error(404, "Insight snapshot not found");
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] tab slice failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to build insight tab slice");
        }
    }

    /** 只重算只读快照；不存在任何写业务动作。 */
    @PostMapping("/refresh")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ApiResponse<Map<String, Object>> refresh(
            @RequestParam(name = "range", defaultValue = InsightWindow.RANGE_24H) String range,
            @RequestParam(name = "systemKey", required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = scopeContext(
                systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_ACTION, principal, httpRequest);
        try {
            InsightSnapshot snapshot = snapshots.buildFresh(range, scope);
            LinkedHashMap<String, Object> body = new LinkedHashMap<>(snapshot.toMap());
            body.put("refreshed", true);
            return ApiResponse.ok(body);
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] refresh failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to refresh insight snapshot");
        }
    }

    @GetMapping("/cache")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> cache(
            @RequestParam(name = "systemKey", required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = scopeContext(
                systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal, httpRequest);
        try {
            return ApiResponse.ok(snapshots.cacheStats(scope));
        } catch (Exception exception) {
            log.warn("[InsightSnapshot] cache stats failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read insight snapshot cache stats");
        }
    }

    /** 规则表自述：支持的时间窗、Tab 键与规则版本，便于前端与 E2E 对账。 */
    @GetMapping("/rules")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> describeRules() {
        LinkedHashMap<String, Object> body = new LinkedHashMap<>();
        body.put("ruleVersion", rules.version());
        body.put("generatorVersion", InsightSnapshotService.GENERATOR_VERSION);
        body.put("ruleCount", rules.size());
        body.put("judgedRuleCount", rules.judgedCount());
        body.put("supportedRanges", InsightWindow.supportedRanges());
        body.put("step", InsightWindow.STEP);
        body.put("stepByRange", InsightWindow.stepByRange());
        body.put("tabKeys", InsightTabKey.orderedKeys());
        body.put("rules", rules.rules().stream().map(rule -> {
            LinkedHashMap<String, Object> row = new LinkedHashMap<>();
            row.put("ruleId", rule.ruleId());
            row.put("metricId", rule.metricId());
            row.put("tabs", rule.tabs().stream().map(InsightTabKey::key).toList());
            row.put("statistic", rule.statistic().name());
            row.put("minimumSampleCount", rule.minimumSampleCount());
            row.put("observationOnly", rule.observationOnly());
            row.put("category", rule.category());
            row.put("ownerDomain", rule.ownerDomain());
            row.put("reviewWindows", rule.reviewWindows());
            return row;
        }).toList());
        return ApiResponse.ok(body);
    }

    /**
     * 追加一条人工处置留痕。★ 不执行任何动作，只写审计表（设计 §6 第 4 步）。
     *
     * ★ B1-R03 审计合同：范围由服务端从快照/授权集合解析（客户端 body 不得指定）；
     *   actor 一律取认证主体，不信任 body 里的 actor 字段；零 scope → 403 且**零写**；
     *   猜他域 snapshotId / 幂等 eventId 命中他域既有行 → 同形 404 零写。
     */
    @PostMapping("/audit")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ApiResponse<Map<String, Object>> recordAudit(
            @RequestBody InsightAuditRequest request,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        try {
            return ApiResponse.ok(audit.record(request, principal));
        } catch (AccessDeniedException exception) {
            // 服务内部解析范围时拒绝：必须穿透到 filter 链 → 403 + 安全审计，不得吞成 500
            throw exception;
        } catch (InsightObjectNotFoundException exception) {
            return ApiResponse.error(404, "Insight object not found");
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightAudit] record failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to record insight audit event");
        }
    }

    /** 单条命中的留痕时间线；他域 finding 与「不存在」同形（空时间线），不回他域任何行。 */
    @GetMapping("/audit")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> auditTimeline(
            @RequestParam(name = "findingId") String findingId,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        try {
            return ApiResponse.ok(audit.timeline(findingId, principal));
        } catch (AccessDeniedException exception) {
            throw exception;
        } catch (IllegalArgumentException exception) {
            return ApiResponse.error(400, exception.getMessage());
        } catch (Exception exception) {
            log.warn("[InsightAudit] timeline failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read insight audit timeline");
        }
    }

    /** 最近操作留痕（运维视图）；只回当前授权可见的行，旧行范围未知（UNKNOWN）仅 SUPER_ADMIN 可见。 */
    @GetMapping("/audit/recent")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> recentAudits(
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        try {
            return ApiResponse.ok(audit.recent(principal));
        } catch (AccessDeniedException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("[InsightAudit] recent failed errorType={}", exception.getClass().getSimpleName());
            return ApiResponse.error(500, "Failed to read recent insight audits");
        }
    }
}
