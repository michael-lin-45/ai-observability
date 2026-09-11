package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.BusinessEventAggRow;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.service.BusinessEventQueryService;
import com.observability.service.BusinessEventService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * 业务埋点控制器 — M1/M2 真实业务埋点入库与聚合。
 *
 * <ul>
 *   <li>POST /api/v1/business-events — 前端埋点入库</li>
 *   <li>GET  /api/v1/business-events/agg — 按维度 groupBy 聚合</li>
 * </ul>
 *
 * <p>错误码（§7.3）：40001=无效 event_type；40002=缺必传维度。
 */
@RestController
@RequestMapping("/api/v1/business-events")
public class BusinessEventController {

    private static final String CARD_CLICK = "mbank_card_click";
    private static final String HUMAN_CLICK = "mbank_human_click";
    private static final String PAGE_VIEW = "mbank_page_view";
    private static final String SESSION_START = "mbank_session_start";
    private static final String ONLINE_HEARTBEAT = "mbank_online_heartbeat";
    private static final String QUESTION_SUBMIT = "mbank_question_submit";
    private static final String CLIENT_TIMING = "mbank_turn_client_timing";
    private static final String ANSWER_PRESENTED = "mbank_answer_presented";
    private static final String SUGGESTION_IMPRESSION = "mbank_suggestion_impression";
    private static final String SUGGESTION_CLICK = "mbank_suggestion_click";
    private static final String TURN_OUTCOME = "mbank_turn_outcome";
    private static final String SESSION_COMPLETE = "mbank_session_complete";
    private static final Set<String> EVENT_TYPES = Set.of(
            CARD_CLICK, HUMAN_CLICK, PAGE_VIEW, SESSION_START, SESSION_COMPLETE,
            ONLINE_HEARTBEAT, QUESTION_SUBMIT, CLIENT_TIMING);
    private static final Set<String> EXTENDED_EVENT_TYPES = Set.of(
            ANSWER_PRESENTED, SUGGESTION_IMPRESSION, SUGGESTION_CLICK, TURN_OUTCOME);
    private static final Set<String> TIMING_RESULTS = Set.of(
            "completed", "error", "cancelled");

    private final BusinessEventService businessEventService;
    private final BusinessEventQueryService queryService;

    public BusinessEventController(BusinessEventService businessEventService,
                                   BusinessEventQueryService queryService) {
        this.businessEventService = businessEventService;
        this.queryService = queryService;
    }

    /** 前端埋点入库 */
    @PostMapping
    public ApiResponse<Void> ingest(@RequestBody BusinessEventIngestRequest req) {
        String eventType = req.getEventType();
        if (!EVENT_TYPES.contains(eventType) && !EXTENDED_EVENT_TYPES.contains(eventType)) {
            return ApiResponse.error(40001, "invalid event_type");
        }
        if (CARD_CLICK.equals(eventType)
                && (req.getCardType() == null || req.getCardType().isBlank())) {
            return ApiResponse.error(40002, "mbank_card_click requires card_type");
        }
        if (HUMAN_CLICK.equals(eventType)
                && (req.getSource() == null || req.getSource().isBlank())) {
            return ApiResponse.error(40002, "mbank_human_click requires source");
        }
        if (PAGE_VIEW.equals(eventType)
                && (req.getPage() == null || req.getPage().isBlank())) {
            return ApiResponse.error(40002, "mbank_page_view requires page");
        }
        if ((SESSION_START.equals(eventType)
                || SESSION_COMPLETE.equals(eventType)
                || ONLINE_HEARTBEAT.equals(eventType)
                || QUESTION_SUBMIT.equals(eventType))
                && (req.getSessionId() == null || req.getSessionId().isBlank())) {
            return ApiResponse.error(40002, eventType + " requires session_id");
        }
        if (CLIENT_TIMING.equals(eventType)
                && (req.getDurationMs() == null
                || req.getDurationMs() < 0
                || req.getDurationMs() > 3_600_000
                || !TIMING_RESULTS.contains(req.getResult()))) {
            return ApiResponse.error(40002,
                    "mbank_turn_client_timing requires bounded duration_ms and valid result");
        }
        if (ANSWER_PRESENTED.equals(eventType)) {
            if (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                    || isBlank(req.getTurnId()) || isBlank(req.getAnswerId())
                    || isBlank(req.getAnswerStatus())) {
                return ApiResponse.error(40002,
                        "mbank_answer_presented requires event_id, session_id, turn_id, answer_id and answer_status");
            }
            if (req.getPresentationVersion() != null && req.getPresentationVersion() < 1) {
                return ApiResponse.error(40002, "presentation_version must be positive");
            }
        }
        if ((SUGGESTION_IMPRESSION.equals(eventType) || SUGGESTION_CLICK.equals(eventType))
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getPage()) || isBlank(req.getSuggestionId()))) {
            return ApiResponse.error(40002,
                    eventType + " requires event_id, session_id, page and suggestion_id");
        }
        if (SUGGESTION_IMPRESSION.equals(eventType) && isBlank(req.getExposureId())) {
            return ApiResponse.error(40002, "mbank_suggestion_impression requires exposure_id");
        }
        if (TURN_OUTCOME.equals(eventType)
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getTurnId()) || isBlank(req.getResult()))) {
            return ApiResponse.error(40002,
                    "mbank_turn_outcome requires event_id, session_id, turn_id and result");
        }
        try {
            boolean inserted = businessEventService.ingest(req);
            return ApiResponse.ok(null, inserted ? "ok" : "duplicate");
        } catch (Exception e) {
            return ApiResponse.error(500, "ingest failed");
        }
    }

    /** 聚合（按维度 groupBy） */
    @GetMapping("/agg")
    public ApiResponse<List<BusinessEventAggRow>> agg(
            @RequestParam String event,
            @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        try {
            Instant fromI = parseInstant(from);
            Instant toI = parseInstant(to);
            return ApiResponse.ok(queryService.aggregate(event, groupBy, fromI, toI));
        } catch (Exception e) {
            return ApiResponse.error(500, "aggregate failed");
        }
    }

    /** 事件计数（M1④ BusinessEventQueryService.getEventCount 直接透出） */
    @GetMapping("/count")
    public ApiResponse<Long> count(
            @RequestParam String event,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        try {
            Instant fromI = parseInstant(from);
            Instant toI = parseInstant(to);
            return ApiResponse.ok(queryService.getEventCount(event, fromI, toI));
        } catch (Exception e) {
            return ApiResponse.error(500, "count failed");
        }
    }

    private Instant parseInstant(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Instant.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
