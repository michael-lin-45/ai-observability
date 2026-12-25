package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.ConsoleSatisfactionRequest;
import com.observability.security.PermissionCodes;
import com.observability.service.SatisfactionService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 满意度控制器
 *
 * GET  /api/v1/ai/satisfaction — 满意度聚合查询
 * POST /api/v1/ai/satisfaction — 提交满意度反馈
 */
@RestController
@RequestMapping("/api/v1/ai/satisfaction")
public class SatisfactionController {

    private final SatisfactionService satisfactionService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.observability.security.SystemScopeService systemScopeService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.observability.service.FeedbackWriteService feedbackWriteService;
    @org.springframework.beans.factory.annotation.Autowired
    private com.observability.security.SecurityAuditService securityAuditService;

    public SatisfactionController(SatisfactionService satisfactionService) {
        this.satisfactionService = satisfactionService;
    }

    /**
     * 获取满意度聚合数据
     */
    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Map<String, Object>> getSatisfaction(
            Instant from, Instant to, String systemKey,
            com.observability.security.CurrentUserPrincipal principal) {
        return getSatisfaction(from, to, systemKey, principal, null);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getSatisfaction(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService,
                httpRequest != null
                        ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                        : (systemKey == null || systemKey.isBlank()
                                ? com.observability.security.SystemScopeRequestParser.ParsedScopeRequest.authorizedSet()
                                : com.observability.security.SystemScopeRequestParser.ParsedScopeRequest.singleSystem(systemKey.trim())),
                PermissionCodes.OBS_INSIGHT_READ,
                principal,
                httpRequest);
        try {
            boolean canReplay = principal != null
                    && systemScopeService.visibleSystemKeys(principal, PermissionCodes.OBS_SESSION_READ)
                            .containsAll(scope.readableSystemKeys());
            Map<String, Object> result = satisfactionService.getSatisfaction(from, to, scope, canReplay);
            return com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result),scope);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch satisfaction data");
        }
    }

    /**
     * 提交满意度反馈
     *
     * Request Body: { "sessionId": "sess_xxx", "messageId": "ai_xxx",
     * "rating": "satisfied", "reason": "可选" }
     *
     * <p>{@code messageId} is optional for the legacy session-level BUS-015
     * contract. When present it is persisted as answer-level feedback and is
     * never silently downgraded to session satisfaction.</p>
     */
    public ApiResponse<Map<String, Object>> submitSatisfaction(Map<String, String> body) {
        try {
            String sessionId = body.get("sessionId");
            String messageId = body.get("messageId");
            String rating = body.get("rating");
            String reason = body.get("reason");

            if (sessionId == null || sessionId.isBlank()) {
                return ApiResponse.error(400, "sessionId is required");
            }
            if (sessionId.length() > 128) {
                return ApiResponse.error(400, "sessionId must be at most 128 characters");
            }
            if (rating == null || rating.isBlank()) {
                return ApiResponse.error(400, "rating is required (satisfied|neutral|unsatisfied)");
            }
            if (!List.of("satisfied", "neutral", "unsatisfied").contains(rating)) {
                return ApiResponse.error(400, "rating must be one of: satisfied, neutral, unsatisfied");
            }
            if (messageId != null && messageId.length() > 128) {
                return ApiResponse.error(400, "messageId must be at most 128 characters");
            }
            if (reason != null && reason.length() > 512) {
                return ApiResponse.error(400, "reason must be at most 512 characters");
            }

            boolean answerScoped = messageId != null && !messageId.isBlank();
            boolean success = answerScoped
                    ? satisfactionService.submitSatisfaction(sessionId, messageId, rating, reason)
                    : satisfactionService.submitSatisfaction(sessionId, rating, reason);
            if (success) {
                Map<String, Object> response = new java.util.LinkedHashMap<>();
                response.put("sessionId", sessionId);
                response.put("rating", rating);
                response.put("scope", answerScoped ? "ANSWER" : "SESSION");
                if (answerScoped) {
                    response.put("messageId", messageId);
                }
                return ApiResponse.ok(response,
                        "Feedback submitted successfully");
            } else {
                return ApiResponse.error(404, answerScoped
                        ? "Answer was not presented: " + messageId
                        : "Session not found: " + sessionId);
            }
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to submit satisfaction: " + e.getMessage());
        }
    }

    /** Authenticated console adapter; the mobile public entry has a separate strict DTO. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('OBS_INSIGHT_ACTION')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> submitSatisfactionStrict(
            @RequestBody ConsoleSatisfactionRequest request,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        if (request == null || request.getSessionId() == null || request.getSessionId().isBlank()
                || request.getSessionId().length() > 128
                || !List.of("satisfied", "neutral", "unsatisfied").contains(request.getRating() == null ? "" : request.getRating())
                || (request.getReason() != null && request.getReason().length() > 512)
                || (request.getMessageId() != null && request.getMessageId().length() > 128)
                || (request.getSystemKey() != null && request.getSystemKey().length() > 64)
                || (request.getProducer() != null && request.getProducer().length() > 128)
                || (blank(request.getSystemKey()) != blank(request.getProducer()))) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid feedback or incomplete identity"));
        }
        try {
            var result = feedbackWriteService.submit(request, principal);
            if (result.code() == 0) return ResponseEntity.ok(ApiResponse.ok(result.data()));
            if (result.code() == 404) {
                if (securityAuditService != null && result.deniedSystemKey() != null) {
                    try { securityAuditService.record(principal, "ACCESS_DENIED", "SESSION_FEEDBACK", request.getSessionId(), "DENIED",
                            Map.of("deniedSystemKey", result.deniedSystemKey(), "reason", "SESSION_SCOPE_NOT_GRANTED"), httpRequest);
                    } catch (RuntimeException auditFailure) { /* Audit failure must not alter the generic refusal. */ }
                }
                return ResponseEntity.status(404).body(ApiResponse.error(404, "Session or answer not found"));
            }
            var response = ApiResponse.<Map<String,Object>>error(409, "AMBIGUOUS_SESSION_ID");
            response.setData(result.data());
            return ResponseEntity.status(409).body(response);
        } catch (Exception failure) {
            return ResponseEntity.status(500).body(ApiResponse.error(500, "Failed to submit feedback"));
        }
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
