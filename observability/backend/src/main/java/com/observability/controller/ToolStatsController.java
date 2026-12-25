package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.service.ToolStatsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;

/**
 * 工具调用统计控制器
 *
 * GET /api/v1/ai/tool-stats — 工具调用统计
 */
@RestController
@RequestMapping("/api/v1/ai/tool-stats")
@PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
public class ToolStatsController {

    private final ToolStatsService toolStatsService;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;

    public ToolStatsController(ToolStatsService toolStatsService) {
        this.toolStatsService = toolStatsService;
    }

    /**
     * 获取工具调用统计
     */
    @GetMapping
    public ApiResponse<Map<String, Object>> getToolStats(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal);
        return com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(toolStatsService.getToolStats(from,to,scope)),scope);
    }
}
