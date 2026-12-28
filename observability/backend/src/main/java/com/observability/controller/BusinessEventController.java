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
            "UPSTREAM_ERROR", "REROUTE_EXHAUSTED", "BUSINESS_REJECTED");
    private static final Set<String> ACTION_TYPES = Set.of(
            "open", "primary_action", "secondary_action");
    /**
     * Server-authority events. A browser reaches the platform only through the bank BFF, and the
     * BFF refuses these three, so the machine channel is the only writer.
     */
    private static final Set<String> SERVER_EVENTS = Set.of(QUESTION_SUBMIT, ANSWER_PRESENTED, TURN_OUTCOME);
    /** Actual mobile-bank routes; {@code home} was missing and broke every non-chat visit. */
    private static final Set<String> DEMO_PAGES = Set.of("home", "account", "wealth", "transfer", "chat");
    private static final Set<String> TERMINAL_RESULTS = Set.of(
            "completed", "chitchat", "fallback", "error", "cancelled");
    private static final Set<String> SETTLED_OUTCOMES = Set.of("SUCCESS", "FAILURE", "CANCELLED");
    private static final Set<String> SETTLED_INFERENCE = Set.of(
            "NOT_ENTERED", "ENTERED", "CONTEXT_LIMIT_FAILURE");
    /** Placeholder identities that must never become a real visitor row. */
    private static final Set<String> PLACEHOLDER_USERS = Set.of("unknown", "未采集");

    @org.springframework.beans.factory.annotation.Autowired
    private com.observability.metrics.MetricRejectionLedger rejectionLedger;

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
        if (scoped) {
            String scopeError = trustedScopeError(req);
            if (scopeError != null) {
                rejectIdentity();
                return ApiResponse.error(40002, scopeError);
            }
            String settledError = settledTurnError(req);
            if (settledError != null) {
                return ApiResponse.error(40002, settledError);
            }
        }
        if (eventType == null || !EVENT_TYPES.contains(eventType) && !EXTENDED_EVENT_TYPES.contains(eventType)) {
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
            if (!scoped) {
                rejectIdentity();
                return ApiResponse.error(40002, "trusted ingest requires system_key and producer");
            }
            boolean inserted = dispatchTrusted(req);
            return ApiResponse.ok(null, inserted ? "ok" : "duplicate");
        } catch (BusinessEventService.UnattributedDemoTurn e) {
            return ApiResponse.error(40002, "event does not match an admitted demo visit or turn");
        } catch (IllegalArgumentException e) {
            return ApiResponse.error(40002, e.getMessage());
        } catch (Exception e) {
            return ApiResponse.error(500, "ingest failed");
        }
    }

    /**
     * One trusted machine-write branch for every controlled event type.
     *
     * <p>The previous implementation hard-coded five admitted types; every other attributed
     * event fell through to the {@code question_submit} admission gate and returned 40002, which
     * is why the browser funnel went dark after the anonymous entry was quarantined.</p>
     */
    private boolean dispatchTrusted(BusinessEventIngestRequest req) {
        String eventType = req.getEventType();
        if (TURN_OUTCOME.equals(eventType) && hasSettledTriple(req)) {
            return businessEventService.ingestSettledTurnOutcome(req);
        }
        return switch (eventType) {
            case PAGE_VIEW -> businessEventService.ingestScopedPageView(req);
            case SESSION_INTERRUPTED -> businessEventService.ingestScopedSessionInterruption(req);
            case SUGGESTION_IMPRESSION -> businessEventService.ingestScopedSuggestionImpression(req);
            case TURN_OUTCOME -> businessEventService.ingestScopedOutcome(req);
            case QUESTION_SUBMIT -> businessEventService.ingestScopedQuestion(req);
            case ANSWER_PRESENTED -> businessEventService.ingestTrustedAnswerPresented(req);
            default -> businessEventService.ingestTrustedBrowserEvent(req);
        };
    }

    /**
     * Directory-backed identity check for a trusted write. The producer must be registered to
     * exactly the system it claims, so both bank stacks pass and a forged system never does.
     */
    private void rejectIdentity() {
        if (rejectionLedger != null) rejectionLedger.record("UNKNOWN", "business-events", "UNREGISTERED_SYSTEM", null);
    }

    private String trustedScopeError(BusinessEventIngestRequest req) {
        String system = req.getSystemKey();
        String producer = req.getProducer();
        if (isBlank(system) || isBlank(producer)) {
            return "trusted ingest requires system_key and producer";
        }
        if (!com.observability.ingest.SystemIdentifiers.system(system)
                || !com.observability.ingest.SystemIdentifiers.producer(producer)) {
            return "invalid trusted system or producer identity";
        }
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof com.observability.security.IngestServicePrincipal principal
                && !principal.allowsSystem(system)) {
            return "INGEST_SYSTEM_DENIED";
        }
        if (systemDirectory == null
                || systemDirectory.systemKeyForProducer(producer).filter(system::equals).isEmpty()) {
            return "producer is not registered for the claimed system";
        }
        if (req.getEventId() != null && !boundedId(req.getEventId(), 128)) {
            return "invalid event_id";
        }
        if (req.getPage() != null && !DEMO_PAGES.contains(req.getPage())) {
            return "unknown page";
        }
        if (!isBlank(req.getUserId()) && req.getUserId().length() > 64) {
            return "invalid user_id";
        }
        return null;
    }

    /** A settled-turn closure is all three fields or none; a partial one is a contract error. */
    private String settledTurnError(BusinessEventIngestRequest req) {
        boolean any = !isBlank(req.getAdmittedAt())
                || !isBlank(req.getTechnicalOutcome())
                || !isBlank(req.getInferenceStatus());
        if (!any) {
            return null;
        }
        if (!TURN_OUTCOME.equals(req.getEventType())) {
            return "settled closure fields are only valid on mbank_turn_outcome";
        }
        if (isBlank(req.getAdmittedAt()) || isBlank(req.getTechnicalOutcome())
                || isBlank(req.getInferenceStatus())) {
            return "settled turn requires admitted_at, technical_outcome and inference_status";
        }
        if (!SETTLED_OUTCOMES.contains(req.getTechnicalOutcome().trim().toUpperCase(java.util.Locale.ROOT))) {
            return "technical_outcome must be SUCCESS, FAILURE or CANCELLED";
        }
        if (!SETTLED_INFERENCE.contains(req.getInferenceStatus().trim().toUpperCase(java.util.Locale.ROOT))) {
            return "inference_status must be NOT_ENTERED, ENTERED or CONTEXT_LIMIT_FAILURE";
        }
        if (parseInstant(req.getAdmittedAt()) == null) {
            return "admitted_at must be an ISO-8601 instant";
        }
        if (!isBlank(req.getResult())
                && !TERMINAL_RESULTS.contains(req.getResult().trim().toLowerCase(java.util.Locale.ROOT))) {
            return "settled turn result is not a controlled terminal";
        }
        return null;
    }

    private static boolean hasSettledTriple(BusinessEventIngestRequest req) {
        return !isBlank(req.getAdmittedAt()) && !isBlank(req.getTechnicalOutcome())
                && !isBlank(req.getInferenceStatus());
    }

    static boolean isPlaceholderUser(String userId) {
        return !isBlank(userId)
                && PLACEHOLDER_USERS.contains(userId.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private static boolean boundedId(String value, int maxLength) {
        return value != null && value.length() <= maxLength && value.matches("[A-Za-z0-9_-]+");
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<List<BusinessEventAggRow>> agg(
            String event, String groupBy, String from, String to, String systemKey,
            com.observability.security.CurrentUserPrincipal principal) {
        return agg(event, groupBy, from, to, systemKey, principal, null);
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
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_METRICS_READ,
                principal, httpRequest);
        return com.observability.security.ScopedReadResponse.unavailable(scope,"LEGACY_EVENT_ATTRIBUTION_UNVERIFIED","governed event MetricQueryPort");
    }

    /** Backwards-compatible overload for direct Java test callers without HttpServletRequest. */
    public ApiResponse<Long> count(
            String event, String from, String to, String systemKey,
            com.observability.security.CurrentUserPrincipal principal) {
        return count(event, from, to, systemKey, principal, null);
    }

    /** 事件计数（M1④ BusinessEventQueryService.getEventCount 直接透出） */
    @GetMapping("/count")
    @PreAuthorize("hasAuthority('OBS_METRICS_READ')")
    public ApiResponse<Long> count(
            @RequestParam String event,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required=false) String systemKey,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.observability.security.CurrentUserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        var parsed = httpRequest != null
                ? com.observability.security.SystemScopeRequestParser.parseGetRequest(httpRequest)
                : com.observability.security.SystemScopeRequestParser.parseLegacySingleKey(systemKey);
        var scope = com.observability.security.ScopedReadResponse.scope(
                systemScopeService, parsed, com.observability.security.PermissionCodes.OBS_METRICS_READ,
                principal, httpRequest);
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
