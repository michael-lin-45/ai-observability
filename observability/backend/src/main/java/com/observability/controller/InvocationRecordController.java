package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.InvocationRecord;
import com.observability.service.InvocationRecordService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 外部调用台账控制器（V23 B4 / 任务分解 M10）。
 *
 * <p>GET /api/v1/invocations?category={all|rag|tool|skill|mcp} — 按类别透出调用台账。
 */
@RestController
@RequestMapping("/api/v1/invocations")
@PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
public class InvocationRecordController {

    private final InvocationRecordService service;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;

    public InvocationRecordController(InvocationRecordService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<InvocationRecord>> list(
            @RequestParam(required = false, defaultValue = "all") String category,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, systemKey, com.observability.security.PermissionCodes.OBS_INSIGHT_READ, principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"SEED_HAS_NO_TRUSTED_SYSTEM_ATTRIBUTION","AGT-016/017/018 governed evidence");
    }
}
