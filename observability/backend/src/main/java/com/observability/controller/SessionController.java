package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.service.SessionService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.util.Map;

/**
 * 会话控制器
 *
 * GET  /api/v1/sessions              — 会话列表（分页+筛选）
 * GET  /api/v1/sessions/{sessionId}  — 会话详情（含 turns）
 * POST /api/v1/sessions              — 接收主应用桥接的会话数据
 */
@RestController
@RequestMapping("/api/v1/sessions")
public class SessionController {

    /** 越权与不存在共用同一句文案，避免用响应差异枚举会话归属（I-10 与 R-41）。 */
    static final String SESSION_NOT_FOUND_MESSAGE = "Session not found";

    private final SessionService sessionService;
    private final com.observability.security.SystemScopeService systemScopeService;
    private final com.observability.security.SecurityAuditService securityAuditService;

    public SessionController(SessionService sessionService,
                            com.observability.security.SystemScopeService systemScopeService,
                            com.observability.security.SecurityAuditService securityAuditService) {
        this.sessionService = sessionService;
        this.systemScopeService = systemScopeService;
        this.securityAuditService = securityAuditService;
    }

    /**
     * 会话列表
     */
    @GetMapping
    @PreAuthorize("hasAuthority('OBS_SESSION_READ')")
    public ApiResponse<Map<String, Object>> listSessions(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String intent,
            @RequestParam(required = false) String agentLevel,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sessionId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false, defaultValue = "0") String page,
            @RequestParam(required = false, defaultValue = "10") String size,
            @RequestParam(required = false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal) {
        try {
            Instant fromInstant = parseInstantOrNull(from);
            Instant toInstant = parseInstantOrNull(to);
            Map<String, Object> result = sessionService.listSessions(
                    fromInstant, toInstant, intent, agentLevel, status,
                    sessionId, userId, channel,
                    parseNonNegativeInt(page, 0), parseNonNegativeInt(size, 10),
                    new com.observability.security.SystemQueryScope(
                            systemKey, systemScopeService.visibleSystemKeys(principal)));
            return ApiResponse.ok(result);
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            // 原样上抛：下面的 catch (Exception) 会把越权压成 200 错误体，既丢 403 也丢审计。
            throw denied;
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to list sessions: " + e.getMessage());
        }
    }

    /**
     * 会话详情
     */
    @GetMapping("/{sessionId}")
    @PreAuthorize("hasAuthority('OBS_SESSION_READ')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSessionDetail(
            @PathVariable String sessionId,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest request) {
        SessionService.SessionDetailAccess access;
        try {
            access = sessionService.findSessionDetailForRead(
                    sessionId == null ? null : sessionId.trim(),
                    new com.observability.security.SystemQueryScope(
                            null, systemScopeService.visibleSystemKeys(principal)));
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            throw denied;
        } catch (Exception e) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "Failed to get session detail: " + e.getMessage()));
        }
        if (access.isFound()) {
            return ResponseEntity.ok(ApiResponse.ok(access.detail()));
        }
        auditScopeDenial(principal, request, sessionId, access.deniedSystemKey());
        // 越权与不存在走同一出口：同状态码、同 code、同文案 ⇒ 响应形态不可区分。
        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(org.springframework.http.HttpStatus.NOT_FOUND.value(),
                        SESSION_NOT_FOUND_MESSAGE));
    }

    /** 只有"确实存在但不在授权范围内"才有可归因的被拒系统；不存在没有归属可记。 */
    private void auditScopeDenial(com.observability.security.CurrentUserPrincipal principal,
                                  jakarta.servlet.http.HttpServletRequest request,
                                  String sessionId, String deniedSystemKey) {
        if (securityAuditService == null || deniedSystemKey == null) {
            return;
        }
        try {
            securityAuditService.record(principal, "ACCESS_DENIED", "SESSION", sessionId, "DENIED",
                    java.util.Map.of("deniedSystemKey", deniedSystemKey,
                            "reason", "SESSION_SCOPE_NOT_GRANTED"), request);
        } catch (RuntimeException ignored) {
            // 审计故障不得把 404 变成 500，也不得让越权尝试看起来成功。
        }
    }

    /**
     * 接收主应用桥接的会话数据（upsert）
     */
    @PostMapping
    @PreAuthorize("hasAuthority('OBS_ADMIN_DIAGNOSTICS')")
    public ApiResponse<Map<String, Object>> upsertSession(@RequestBody Map<String, Object> body) {
        try {
            sessionService.upsertSession(body);
            return ApiResponse.ok(Map.of("status", "ok"));
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to upsert session: " + e.getMessage());
        }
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
