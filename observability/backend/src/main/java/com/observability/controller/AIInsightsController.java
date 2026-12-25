package com.observability.controller;

import com.observability.dto.AIInsightVO;
import com.observability.dto.ApiResponse;
import com.observability.insight.InsightScopeContext;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import com.observability.service.AIInsightsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

/**
 * AI 洞察查询控制器（B1-R03：范围贯穿）。
 *
 * GET /api/v1/ai/insights — AI 洞察聚合数据
 *
 * ★ 查询范围一律服务端解析：`systemKey` 参数与登录身份只能**收窄**授权集合；
 *   零 scope 抛 AccessDeniedException 穿透到 filter 链（403 + 安全审计），
 *   不落入泛型 catch 被吞成 500。
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AIInsightsController {

    private final AIInsightsService aiInsightsService;
    private final SystemScopeService systemScopeService;

    public AIInsightsController(AIInsightsService aiInsightsService,
                                SystemScopeService systemScopeService) {
        this.aiInsightsService = aiInsightsService;
        this.systemScopeService = systemScopeService;
    }

    /**
     * 获取 AI 洞察聚合数据
     *
     * @param type 洞察类型：confidence / extraction / rewrite（不指定返回全部）
     * @param from 开始时间 ISO 8601（可选，默认最近 24 小时）
     * @param to   结束时间 ISO 8601（可选，默认现在）
     */
    @GetMapping("/insights")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<AIInsightVO> getInsights(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            AIInsightVO vo = aiInsightsService.getInsights(from, to, scope.appliedSystems());
            return ApiResponse.ok(vo);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch AI insights: " + e.getMessage());
        }
    }

    /**
     * 统一准确率分析报告（趋势 + 改写表 + 根因 TOP3 + 混淆矩阵）
     * 供前端 AccuracyTab 单端点消费，修复前后端契约错配。
     */
    @GetMapping("/accuracy-report")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getAccuracyReport(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(aiInsightsService.getAccuracyReport(from, to, scope.appliedSystems()));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch accuracy report: " + e.getMessage());
        }
    }

    /**
     * 混淆矩阵
     */
    @GetMapping("/confusion-matrix")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getConfusionMatrix(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            Map<String, Object> result = aiInsightsService.getConfusionMatrix(from, to, scope.appliedSystems());
            return ApiResponse.ok(result);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch confusion matrix: " + e.getMessage());
        }
    }

    /**
     * 诊断端点（OBS_ADMIN_DIAGNOSTICS）：同样按授权范围过滤，不泄漏他域指标值。
     */
    @GetMapping("/debug/metric-names")
    @PreAuthorize("hasAuthority('OBS_ADMIN_DIAGNOSTICS')")
    public Map<String, Object> debugMetricNames(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_ADMIN_DIAGNOSTICS,
                principal, httpRequest);
        return aiInsightsService.debugMetricNames(scope.appliedSystems());
    }

    @GetMapping("/debug/metric-samples")
    @PreAuthorize("hasAuthority('OBS_ADMIN_DIAGNOSTICS')")
    public Map<String, Object> debugMetricSamples(
            @RequestParam(defaultValue = "agent.rewrite.accuracy") String metricName,
            @RequestParam(defaultValue = "5") int limit,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_ADMIN_DIAGNOSTICS,
                principal, httpRequest);
        return aiInsightsService.debugMetricSamples(metricName, limit, scope.appliedSystems());
    }
}
