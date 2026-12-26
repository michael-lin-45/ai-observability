package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.security.SecurityAuditService;
import com.observability.security.SystemScopeService;
import com.observability.service.SessionService;
import com.observability.session.LegacySessionBridgeException;
import com.observability.session.LegacySessionBridgeRequest;
import com.observability.session.LegacySessionBridgeService;
import com.observability.session.SessionEventHttpResponses;
import com.observability.session.SessionEventIngestRequest;
import com.observability.session.SessionEventIngestResult;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会话控制器
 *
 * GET  /api/v1/sessions               — 会话列表（分页+筛选）
 * GET  /api/v1/sessions/resolve-link  — 旧链接兼容解析（L-3：唯一授权命中 302）
 * GET  /api/v1/sessions/{sessionId}   — 会话详情（含 turns；可选 systemKey+producer 精确三元组）
 * POST /api/v1/sessions               — 旧 Bridge 受控兼容入口（人类诊断权限 + CSRF，§N.10.2）
 */
@RestController
@RequestMapping("/api/v1/sessions")
public class SessionController {

    /** 越权与不存在共用同一句文案，避免用响应差异枚举会话归属（I-10 与 R-41）。 */
    static final String SESSION_NOT_FOUND_MESSAGE = "Session not found";
    /** 多命中不静默择新：真实 409 + 授权内候选（§N.7.1，OJ-IDENT-06）。 */
    static final String AMBIGUOUS_SESSION_CODE = "AMBIGUOUS_SESSION_ID";
    /** 只给 systemKey 或只给 producer 是真实 400，不静默补全另一半身份。 */
    static final String PARTIAL_IDENTITY_MESSAGE = "systemKey and producer must be provided together";

    private final SessionService sessionService;
    private final LegacySessionBridgeService legacySessionBridgeService;
    private final SystemScopeService systemScopeService;
    private final SecurityAuditService securityAuditService;

    public SessionController(SessionService sessionService,
                             LegacySessionBridgeService legacySessionBridgeService,
                             SystemScopeService systemScopeService,
                             SecurityAuditService securityAuditService) {
        this.sessionService = sessionService;
        this.legacySessionBridgeService = legacySessionBridgeService;
        this.systemScopeService = systemScopeService;
        this.securityAuditService = securityAuditService;
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Map<String, Object>> listSessions(
            String from, String to, String intent, String agentLevel, String status,
            String sessionId, String userId, String channel, String page, String size,
            String systemKey, com.observability.security.CurrentUserPrincipal principal) {
        return listSessions(from, to, intent, agentLevel, status, sessionId, userId, channel, page, size, systemKey, principal, null).getBody();
    }

    /**
     * 会话列表
     */
    @GetMapping
    @PreAuthorize("hasAuthority('OBS_SESSION_READ')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> listSessions(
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
                    com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_SESSION_READ,
                principal, httpRequest);
        Instant fromInstant;
        Instant toInstant;
        try {
            fromInstant = parseInstantOrNull(from);
            toInstant = parseInstantOrNull(to);
        } catch (java.time.format.DateTimeParseException invalid) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid session date range"));
        }
        if (fromInstant != null && toInstant != null && fromInstant.isAfter(toInstant)) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid session date range"));
        }
        try {
            Map<String, Object> result = sessionService.listSessions(
                    fromInstant, toInstant, intent, agentLevel, status,
                    sessionId, userId, channel,
                    parseNonNegativeInt(page, 0), parseNonNegativeInt(size, 10),
                    scope);
            return ResponseEntity.ok(com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result), scope));
        } catch (com.observability.security.ScopeRequestException | org.springframework.security.access.AccessDeniedException propagated) {
            // 原样上抛：下面的 catch (Exception) 会把越权压成 200 错误体，既丢 403 也丢审计。
            throw propagated;
        } catch (Exception e) {
            return ResponseEntity.ok(ApiResponse.error(500, "Failed to list sessions: " + e.getMessage()));
        }
    }

    /**
     * L-3 显式深链解析入口：唯一授权命中 302 到同源 /obs/session 三元组链接；0/多命中 404/409。
     * JSON 详情接口本身绝不 302 到 HTML（§N.7.1）。
     */
    @GetMapping("/resolve-link")
    @PreAuthorize("hasAuthority('OBS_SESSION_READ')")
    public ResponseEntity<?> resolveLink(
            @RequestParam String sessionId,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest request) {
        SessionService.SessionDetailResolution resolution;
        try {
            resolution = resolveForRead(sessionId, null, null, principal, page, size);
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            throw denied;
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "Failed to resolve session link: " + e.getMessage()));
        }
        return respondToResolution(resolution, principal, request, sessionId, true);
    }

    /**
     * 会话详情：systemKey+producer 同时提供为精确三元组读取；均缺为旧兼容解析（0/1/多命中）；
     * 只提供其一返回真实 400（§N.7.1）。
     */
    @GetMapping("/{sessionId}")
    @PreAuthorize("hasAuthority('OBS_SESSION_READ')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSessionDetail(
            @PathVariable String sessionId,
            @RequestParam(required = false) String systemKey,
            @RequestParam(required = false) String producer,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest request) {
        SessionService.SessionDetailResolution resolution;
        try {
            resolution = resolveForRead(sessionId, systemKey, producer, principal, page, size);
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            throw denied;
        } catch (IllegalArgumentException partial) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(ApiResponse.error(HttpStatus.BAD_REQUEST.value(), PARTIAL_IDENTITY_MESSAGE));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.error(500, "Failed to get session detail: " + e.getMessage()));
        }
        @SuppressWarnings("unchecked")
        ResponseEntity<ApiResponse<Map<String, Object>>> typed =
                (ResponseEntity<ApiResponse<Map<String, Object>>>) (ResponseEntity<?>) respondToResolution(
                        resolution, principal, request, sessionId, false);
        return typed;
    }

    /**
     * 旧 Bridge 受控兼容入口（§N.10.2）：保持人类 OBS_ADMIN_DIAGNOSTICS + CSRF 合同，
     * typed body 转可靠事件单一投影；旧 flat map 缺身份/幂等材料返回 400
     * LEGACY_BRIDGE_IDENTITY_REQUIRED，不再保留投影 upsert 第二写路径。
     */
    @PostMapping
    @PreAuthorize("hasAuthority('OBS_ADMIN_DIAGNOSTICS')")
    public ResponseEntity<com.observability.session.SessionEventIngestResponse> upsertSession(
            @RequestBody(required = false) LegacySessionBridgeRequest body,
            @org.springframework.security.core.annotation.AuthenticationPrincipal
                    com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest request) {
        try {
            SessionEventIngestResult result = legacySessionBridgeService.ingest(body, principal);
            return SessionEventHttpResponses.forOutcome(result);
        } catch (LegacySessionBridgeException refused) {
            return SessionEventHttpResponses.of(refused.status(), refused.code(),
                    eventIdOf(body), "REJECTED", refused.getMessage());
        } catch (org.springframework.security.access.AccessDeniedException denied) {
            auditBridgeScopeDenial(principal, request, body);
            throw denied;
        }
    }

    private static String eventIdOf(LegacySessionBridgeRequest body) {
        SessionEventIngestRequest event = body == null ? null : body.event();
        return event == null ? null : event.eventId();
    }

    private SessionService.SessionDetailResolution resolveForRead(
            String sessionId, String systemKey, String producer,
            com.observability.security.CurrentUserPrincipal principal,
            String page, String size) {
        // Fail closed if access revision service is unavailable (E03).
        systemScopeService.currentAccessRevision();
        return sessionService.resolveSessionForRead(
                sessionId == null ? null : sessionId.trim(),
                trimToNull(systemKey), trimToNull(producer),
                new com.observability.security.SystemQueryScope(
                        null,
                        systemScopeService.visibleSystemKeys(
                                principal, com.observability.security.PermissionCodes.OBS_SESSION_READ)),
                parseNonNegativeInt(page, 0),
                parseNonNegativeInt(size, SessionService.CANDIDATE_PAGE_SIZE));
    }

    /** Shared response shaping for the two read endpoints; {@code redirect} only applies to resolve-link. */
    private ResponseEntity<?> respondToResolution(SessionService.SessionDetailResolution resolution,
                                                  com.observability.security.CurrentUserPrincipal principal,
                                                  jakarta.servlet.http.HttpServletRequest request,
                                                  String sessionId,
                                                  boolean redirect) {
        return switch (resolution.status()) {
            case FOUND -> redirect
                    ? ResponseEntity.status(HttpStatus.FOUND)
                            .location(java.net.URI.create(String.valueOf(resolution.detail().get("canonicalUrl"))))
                            .<Object>build()
                    : ResponseEntity.ok(ApiResponse.ok(resolution.detail()));
            case NOT_FOUND -> {
                auditScopeDenial(principal, request, sessionId, resolution.deniedSystemKey());
                // 越权与不存在走同一出口：同状态码、同 code、同文案 ⇒ 响应形态不可区分。
                yield ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(ApiResponse.error(HttpStatus.NOT_FOUND.value(), SESSION_NOT_FOUND_MESSAGE));
            }
            case AMBIGUOUS -> {
                // 契约封套与 ApiResponse 不同：code 是字符串 AMBIGUOUS_SESSION_ID（§N.7.1），
                // data 只含授权内候选；不静默择新，让调用方拿三元组自行消歧。
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("code", AMBIGUOUS_SESSION_CODE);
                body.put("message", "Multiple authorized sessions share this session id; "
                        + "provide systemKey and producer to disambiguate");
                body.put("data", ambiguousPayload(sessionId, resolution));
                yield ResponseEntity.status(HttpStatus.CONFLICT).body(body);
            }
        };
    }

    /** 候选只含授权内字段。totalElements 用授权内总数，不用本页长度，也不回传他域行数或页上限。 */
    private static Map<String, Object> ambiguousPayload(String sessionId,
                                                        SessionService.SessionDetailResolution resolution) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (SessionService.SessionCandidate candidate : resolution.candidates()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("systemKey", candidate.systemKey());
            item.put("producer", candidate.producer());
            item.put("sessionId", candidate.sessionId());
            item.put("displayName", candidate.displayName());
            item.put("canonicalUrl", candidate.canonicalUrl());
            payload.add(item);
        }
        int pageSize = resolution.candidateSize();
        long total = resolution.candidateTotal();
        int totalPages = pageSize <= 0 ? 0 : (int) ((total + pageSize - 1) / pageSize);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("candidates", payload);
        data.put("totalElements", total);
        data.put("totalPages", totalPages);
        data.put("number", resolution.candidatePage());
        data.put("size", pageSize);
        return data;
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

    /** Bridge 越权写入审计：被拒目标就是 body 声明的 systemKey（登记解析已核一致，仅授权不足）。 */
    private void auditBridgeScopeDenial(com.observability.security.CurrentUserPrincipal principal,
                                        jakarta.servlet.http.HttpServletRequest request,
                                        LegacySessionBridgeRequest body) {
        if (securityAuditService == null || body == null || body.systemKey() == null) {
            return;
        }
        try {
            securityAuditService.record(principal, "ACCESS_DENIED", "SESSION_BRIDGE", body.systemKey(),
                    "DENIED",
                    java.util.Map.of("deniedSystemKey", body.systemKey(),
                            "reason", "LEGACY_BRIDGE_SYSTEM_SCOPE_NOT_GRANTED"), request);
        } catch (RuntimeException ignored) {
            // 审计故障不得把 403 变成 500。
        }
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Instant parseInstantOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        return Instant.parse(value.trim());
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
