package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.UnsatisfiedBlock;
import com.observability.insight.InsightScopeContext;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.SystemScopeService;
import com.observability.service.InsightsEngineService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 洞察引擎控制器（T-A，核心新开发；B1-R03 范围贯穿）。
 *
 * <p>暴露 6 个 REST 端点（设计 §4.1 / 主文档 §9.6），统一返回 {@code ApiResponse{code,message,data}}：
 * <ul>
 *   <li>GET  /api/v1/ai/insights-report              — 聚合报告（带缓存，按范围段隔离）</li>
 *   <li>GET  /api/v1/ai/insights/bottlenecks         — 瓶颈（L1 确定性）</li>
 *   <li>GET  /api/v1/ai/insights/root-cause/{sid}    — 慢会话根因（L2 模糊）</li>
 *   <li>GET  /api/v1/ai/insights/unsatisfied         — 不满意聚类（L2 模糊）</li>
 *   <li>GET  /api/v1/ai/insights/conversion          — 转化漏斗（L1 确定性）</li>
 *   <li>GET  /api/v1/ai/insights/actions             — 优化建议 Top10（L2 模糊）</li>
 *   <li>POST /api/v1/ai/insights/refresh             — 清当前范围缓存重算</li>
 * </ul>
 *
 * <p>每个洞察 VO 均带 boundary / confidence / requiresApproval 字段（T-L 三层边界，见 InsightsEngineService）。
 *
 * <p>★ B1-R03：范围在 try 块外解析（零 scope → AccessDeniedException → 403 + 安全审计）；
 *   报告缓存按范围段键控，refresh 只清当前范围，他域 sessionId 与「不存在」同形。
 */
@RestController
@RequestMapping("/api/v1/ai")
public class InsightsEngineController {

    private final InsightsEngineService insightsEngineService;
    private final SystemScopeService systemScopeService;

    public InsightsEngineController(InsightsEngineService insightsEngineService,
                                    SystemScopeService systemScopeService) {
        this.insightsEngineService = insightsEngineService;
        this.systemScopeService = systemScopeService;
    }

    /** 聚合报告（带缓存） */
    @GetMapping("/insights-report")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getInsightsReport(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.generateReport(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to generate insights report: " + e.getMessage());
        }
    }

    /** 瓶颈（L1 确定性聚合） */
    @GetMapping("/insights/bottlenecks")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<List<Map<String, Object>>> getBottlenecks(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.analyzePerformance(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to analyze bottlenecks: " + e.getMessage());
        }
    }

    /** 慢会话根因（L2 模糊推断；他域会话与不存在同形） */
    @GetMapping("/insights/root-cause/{sessionId}")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getRootCause(
            @PathVariable String sessionId,
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.analyzeSlowSession(sessionId, scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to analyze root cause: " + e.getMessage());
        }
    }

    /** 不满意会话共性聚类（L2 模糊推断） */
    @GetMapping("/insights/unsatisfied")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<UnsatisfiedBlock> getUnsatisfied(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.clusterUnsatisfied(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to cluster unsatisfied: " + e.getMessage());
        }
    }

    /** 转化漏斗（L1 确定性计数） */
    @GetMapping("/insights/conversion")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getConversion(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.analyzeConversion(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to analyze conversion: " + e.getMessage());
        }
    }

    /** 优化建议 Top10（L2 模糊建议） */
    @GetMapping("/insights/actions")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<List<Map<String, Object>>> getActions(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.suggestActions(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to suggest actions: " + e.getMessage());
        }
    }

    /** 清当前范围缓存重算 */
    @PostMapping("/insights/refresh")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ApiResponse<Map<String, Object>> refresh(
            @RequestParam(required = false) String systemKey,
            @AuthenticationPrincipal CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        InsightScopeContext scope = InsightScopeContext.resolve(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_ACTION,
                principal, httpRequest);
        try {
            return ApiResponse.ok(insightsEngineService.refresh(scope));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to refresh insights: " + e.getMessage());
        }
    }
}
