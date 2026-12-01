package com.observability.controller;

import com.observability.dto.ApiResponse;
import com.observability.dto.BusinessEventAggRow;
import com.observability.dto.BusinessEventIngestRequest;
import com.observability.service.BusinessEventQueryService;
import com.observability.service.BusinessEventService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.prepost.PreAuthorize;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 业务埋点控制器 — M1/M2 真实业务埋点入库与聚合。
 *
 * <ul>
 *   <li>GET  /api/v1/business-events/agg — 按维度 groupBy 聚合</li>
 *   <li>匿名/机器写入不再由本控制器提供：浏览器埋点走精确公开入口
 *       {@code POST /api/v1/public/business-events}（{@link com.observability.ingest.PublicBusinessEventController}），
 *       本类的 {@code ingest} 只保留旧 DTO 的业务校验契约，无 HTTP 映射。</li>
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
    private static final String RESULT_CARD_IMPRESSION = "mbank_result_card_impression";
    private static final String RESULT_CARD_CLICK = "mbank_result_card_click";
    private static final String BUSINESS_FLOW_STARTED = "mbank_business_flow_started";
    private static final String BUSINESS_FLOW_COMPLETED = "mbank_business_flow_completed";
    private static final String SESSION_COMPLETE = "mbank_session_complete";
    private static final String SESSION_INTERRUPTED = "mbank_session_interrupted";
    private static final Set<String> EVENT_TYPES = Set.of(
            CARD_CLICK, HUMAN_CLICK, PAGE_VIEW, SESSION_START, SESSION_COMPLETE,
            ONLINE_HEARTBEAT, QUESTION_SUBMIT, CLIENT_TIMING);
    private static final Set<String> EXTENDED_EVENT_TYPES = Set.of(
            ANSWER_PRESENTED, SUGGESTION_IMPRESSION, SUGGESTION_CLICK, TURN_OUTCOME, SESSION_INTERRUPTED,
            RESULT_CARD_IMPRESSION, RESULT_CARD_CLICK,
            BUSINESS_FLOW_STARTED, BUSINESS_FLOW_COMPLETED);
    private static final Set<String> TIMING_RESULTS = Set.of(
            "completed", "error", "cancelled");
    private static final Set<String> FLOW_SUCCESS_RESULTS = Set.of("SUCCESS", "ACCEPTED");
    private static final Set<String> OUTCOME_REASONS = Set.of(
            "DEPENDENCY_UNAVAILABLE", "OUT_OF_SCOPE", "UNABLE_TO_ANSWER",
            "UPSTREAM_ERROR", "REROUTE_EXHAUSTED");
    private static final Set<String> ACTION_TYPES = Set.of(
            "open", "primary_action", "secondary_action");
    private static final Map<String, String> DEMO_VISIT_OWNERS = Map.of(
            "mbank-demo", "mobile-ai-bank-agent",
            "mobile-bank-jiuwen-java", "mobile-bank-jiuwen-java-workflow");
    private static final Set<String> DEMO_PAGES = Set.of("chat", "transfer", "wealth", "account");
    private static final Set<String> DEMO_TERMINAL_RESULTS = Set.of("completed", "chitchat", "fallback", "error");

    private final BusinessEventService businessEventService;
    private final BusinessEventQueryService queryService;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.security.SystemScopeService systemScopeService;
    @org.springframework.beans.factory.annotation.Autowired private com.observability.ingest.SystemDirectory systemDirectory;

    public BusinessEventController(BusinessEventService businessEventService,
                                   BusinessEventQueryService queryService) {
        this.businessEventService = businessEventService;
        this.queryService = queryService;
    }

    /** 机机鉴权埋点入库（受 IngestTokenFilter Bearer Token 保护） */
    @org.springframework.web.bind.annotation.PostMapping
    public ApiResponse<Void> ingest(@RequestBody BusinessEventIngestRequest req) {
        String eventType = req.getEventType();
        boolean scoped = req.getSystemKey() != null || req.getProducer() != null;
        if (SESSION_INTERRUPTED.equals(eventType) && !scoped) {
            return ApiResponse.error(40002, "client interruption requires demo scope");
        }
        if (scoped && !validScopedDemoEvent(req)) {
            return ApiResponse.error(40002, "invalid scoped demo event");
        }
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
        if (TURN_OUTCOME.equals(eventType)
                && ("fallback".equalsIgnoreCase(req.getResult())
                || "error".equalsIgnoreCase(req.getResult()))
                && (isBlank(req.getOutcomeReason())
                || !OUTCOME_REASONS.contains(req.getOutcomeReason()))) {
            return ApiResponse.error(40002,
                    "fallback/error turn outcome requires controlled outcome_reason");
        }
        if (RESULT_CARD_IMPRESSION.equals(eventType)
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getTurnId()) || isBlank(req.getSearchId())
                || isBlank(req.getCardId()) || isBlank(req.getExposureId())
                || isBlank(req.getCardType()) || req.getPosition() == null
                || req.getPosition() < 0)) {
            return ApiResponse.error(40002,
                    "mbank_result_card_impression requires correlated card exposure fields");
        }
        if (RESULT_CARD_CLICK.equals(eventType)
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getTurnId()) || isBlank(req.getSearchId())
                || isBlank(req.getCardId()) || isBlank(req.getExposureId())
                || isBlank(req.getCardType()) || isBlank(req.getActionType())
                || !ACTION_TYPES.contains(req.getActionType()))) {
            return ApiResponse.error(40002,
                    "mbank_result_card_click requires correlated card click fields");
        }
        if (BUSINESS_FLOW_STARTED.equals(eventType)
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getTurnId()) || isBlank(req.getFlowId())
                || isBlank(req.getCardId()) || isBlank(req.getBusinessType())
                || isBlank(req.getUserId()))) {
            return ApiResponse.error(40002,
                    "mbank_business_flow_started requires correlated flow fields");
        }
        if (BUSINESS_FLOW_COMPLETED.equals(eventType)
                && (isBlank(req.getEventId()) || isBlank(req.getSessionId())
                || isBlank(req.getTurnId()) || isBlank(req.getFlowId())
                || isBlank(req.getBusinessType())
                || !FLOW_SUCCESS_RESULTS.contains(req.getResult()))) {
            return ApiResponse.error(40002,
                    "mbank_business_flow_completed requires SUCCESS or ACCEPTED result");
        }
        try {
            boolean inserted;
            if (!scoped) {
                inserted = businessEventService.ingest(req);
            } else if (PAGE_VIEW.equals(eventType)) {
                inserted = businessEventService.ingestScopedPageView(req);
            } else if (TURN_OUTCOME.equals(eventType)) {
                inserted = businessEventService.ingestScopedOutcome(req);
            } else if (SUGGESTION_IMPRESSION.equals(eventType)) {
                inserted = businessEventService.ingestScopedSuggestionImpression(req);
            } else if (SESSION_INTERRUPTED.equals(eventType)) {
                inserted = businessEventService.ingestScopedSessionInterruption(req);
            } else {
                inserted = businessEventService.ingestScopedQuestion(req);
            }
            return ApiResponse.ok(null, inserted ? "ok" : "duplicate");
        } catch (BusinessEventService.UnattributedDemoTurn e) {
            return ApiResponse.error(40002, "event does not match an admitted demo visit or turn");
        } catch (Exception e) {
            return ApiResponse.error(500, "ingest failed");
        }
    }

    private boolean validScopedDemoEvent(BusinessEventIngestRequest req) {
        String system = req.getSystemKey();
        String producer = req.getProducer();
        if (system == null || producer == null || !producer.equals(DEMO_VISIT_OWNERS.get(system))
                || !boundedId(req.getEventId(), 100) || !boundedId(req.getUserId(), 64)) {
            return false;
        }
        return req.getEventType() != null && systemDirectory != null
                && systemDirectory.systemKeyForProducer(producer).filter(system::equals).isPresent()
                && switch (req.getEventType()) {
                    case PAGE_VIEW -> req.getPage() != null && DEMO_PAGES.contains(req.getPage())
                            && (req.getSessionId() == null || boundedId(req.getSessionId(), 64));
                    case QUESTION_SUBMIT -> boundedId(req.getSessionId(), 64) && boundedId(req.getTurnId(), 96);
                    case SESSION_INTERRUPTED -> boundedId(req.getSessionId(), 64);
                    case TURN_OUTCOME -> boundedId(req.getSessionId(), 64) && boundedId(req.getTurnId(), 96)
                            && req.getResult() != null && DEMO_TERMINAL_RESULTS.contains(req.getResult());
                    case SUGGESTION_IMPRESSION -> boundedId(req.getSessionId(), 64)
                            && boundedId(req.getExposureId(), 80) && req.getSuggestionId() != null
                            && req.getSuggestionId().matches("prompt-(home|post-answer)-[0-3]")
                            && "chat".equals(req.getPage());
                    default -> false;
                };
    }

    private static boolean boundedId(String value, int maxLength) {
        return value != null && value.length() <= maxLength && value.matches("[A-Za-z0-9_-]+");
    }

    /** 聚合（按维度 groupBy） */
    @GetMapping("/agg")
    @PreAuthorize("hasAuthority('OBS_METRICS_READ')")
    public ApiResponse<List<BusinessEventAggRow>> agg(
            @RequestParam String event,
            @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"LEGACY_EVENT_ATTRIBUTION_UNVERIFIED","governed event MetricQueryPort");
    }

    /** 事件计数（M1④ BusinessEventQueryService.getEventCount 直接透出） */
    @GetMapping("/count")
    @PreAuthorize("hasAuthority('OBS_METRICS_READ')")
    public ApiResponse<Long> count(
            @RequestParam String event,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal) {
        var scope=com.observability.security.ScopedReadResponse.scope(systemScopeService,systemKey,principal);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"LEGACY_EVENT_ATTRIBUTION_UNVERIFIED","governed event MetricQueryPort");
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
