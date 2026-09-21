package com.observability.ingest;

import com.observability.dto.ApiResponse;
import com.observability.service.SatisfactionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Exact anonymous answer-feedback boundary; it never silently downgrades to session CSAT. */
@RestController
@RequestMapping("/api/v1/public/answer-feedback")
public class PublicAnswerFeedbackController {

    private final SatisfactionService satisfactionService;

    public PublicAnswerFeedbackController(SatisfactionService satisfactionService) {
        this.satisfactionService = satisfactionService;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> submit(@RequestBody AnswerFeedbackRequest request) {
        if (request == null || blank(request.getSessionId()) || blank(request.getMessageId())) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400, "session_id and message_id are required"));
        }
        if (request.getSessionId().length() > 128 || request.getMessageId().length() > 128) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400,
                    "session_id and message_id must be at most 128 characters"));
        }
        if (blank(request.getRating()) || !List.of("satisfied", "neutral", "unsatisfied")
                .contains(request.getRating().toLowerCase())) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400,
                    "rating must be one of: satisfied, neutral, unsatisfied"));
        }
        if (request.getReason() != null && request.getReason().length() > 512) {
            return ResponseEntity.badRequest().body(ApiResponse.error(400,
                    "reason must be at most 512 characters"));
        }
        boolean success = satisfactionService.submitSatisfaction(
                request.getSessionId().trim(), request.getMessageId().trim(),
                request.getRating().trim().toLowerCase(), request.getReason());
        if (!success) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(404, "Answer was not presented"));
        }
        return ResponseEntity.ok(ApiResponse.ok(Map.of(
                "sessionId", request.getSessionId().trim(),
                "messageId", request.getMessageId().trim(),
                "rating", request.getRating().trim().toLowerCase(),
                "scope", "ANSWER")));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
