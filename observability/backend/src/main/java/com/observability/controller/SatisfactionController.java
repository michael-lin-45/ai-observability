package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.ingest.AnswerFeedbackRequest;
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

    public SatisfactionController(SatisfactionService satisfactionService) {
        this.satisfactionService = satisfactionService;
    }

    /**
     * 获取满意度聚合数据
     */
    @GetMapping
    @PreAuthorize("hasAuthority('OBS_INSIGHT_READ')")
    public ApiResponse<Map<String, Object>> getSatisfaction(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        try {
            Map<String, Object> result = satisfactionService.getSatisfaction(from, to,scope);
            return com.observability.security.ScopedReadResponse.withScope(ApiResponse.ok(result),scope);
        } catch (Exception e) {
            return ApiResponse.error(500, "Failed to fetch satisfaction data: " + e.getMessage());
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

    /** Strict JSON adapter for the legacy anonymous compatibility path. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> submitSatisfactionStrict(
            @RequestBody AnswerFeedbackRequest request) {
        Map<String, String> body = new java.util.LinkedHashMap<>();
        if (request != null) {
            body.put("sessionId", request.getSessionId());
            body.put("messageId", request.getMessageId());
            body.put("rating", request.getRating());
            body.put("reason", request.getReason());
        }
        ApiResponse<Map<String, Object>> result = submitSatisfaction(body);
        int code = result.getCode();
        HttpStatus status = code == 0
                ? HttpStatus.OK
                : code == 404 ? HttpStatus.NOT_FOUND
                : code >= 500 ? HttpStatus.INTERNAL_SERVER_ERROR
                : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).body(result);
    }
}
