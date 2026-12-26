package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.AuxModelSummaryVO;
import com.observability.security.CurrentUserPrincipal;
import com.observability.security.PermissionCodes;
import jakarta.servlet.http.HttpServletRequest;
import com.observability.security.ScopedReadResponse;
import com.observability.security.SystemQueryScope;
import com.observability.security.SystemScopeService;
import com.observability.service.AuxModelSummaryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Authorized read endpoint for collected model calls separated by model kind
 * ({@code ALL | GENERATION | EMBEDDING | RERANK | RECOMMENDATION}).
 *
 * <p>Always returns {@code dataScope = "COLLECTED_CALLS"}. Never claims governed
 * catalog metric status and strictly enforces server-resolved system scopes.</p>
 */
@RestController
@RequestMapping("/api/v1/ai/model-calls")
public class AuxModelController {

    private final AuxModelSummaryService auxModelSummaryService;
    private final SystemScopeService systemScopeService;

    public AuxModelController(AuxModelSummaryService auxModelSummaryService,
                              SystemScopeService systemScopeService) {
        this.auxModelSummaryService = auxModelSummaryService;
        this.systemScopeService = systemScopeService;
    }

    @GetMapping("/summary")
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<AuxModelSummaryVO> getModelCallsSummary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            HttpServletRequest request,
            @RequestParam(required = false, defaultValue = "ALL") String modelKind,
            @AuthenticationPrincipal CurrentUserPrincipal principal) {
        SystemQueryScope scope = ScopedReadResponse.scope(systemScopeService, request,
                PermissionCodes.OBS_INSIGHT_READ, principal);
        try {
            AuxModelSummaryVO summary = auxModelSummaryService.queryModelCallsSummary(
                    scope.readableSystemKeys(), from, to, modelKind);
            return ScopedReadResponse.withScope(ApiResponse.ok(summary), scope);
        } catch (AccessDeniedException denied) {
            throw denied;
        } catch (IllegalArgumentException invalid) {
            return ApiResponse.error(400, invalid.getMessage());
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to query model calls summary");
        }
    }
}
