package com.observability.ingest;

import com.observability.dto.BusinessEventIngestRequest;

import java.util.List;
import java.util.Set;

/** Shared validation for the new public business-event boundary. */
public final class PublicBusinessEventValidator {

    private static final Set<String> EVENT_TYPES = Set.of(
            "mbank_card_click", "mbank_human_click", "mbank_page_view", "mbank_session_start",
            "mbank_online_heartbeat", "mbank_question_submit", "mbank_turn_client_timing",
            "mbank_answer_presented", "mbank_suggestion_impression", "mbank_suggestion_click",
            "mbank_turn_outcome", "mbank_result_card_impression", "mbank_result_card_click",
            "mbank_business_flow_started", "mbank_business_flow_completed", "mbank_session_complete");
    private static final Set<String> TIMING_RESULTS = Set.of("completed", "error", "cancelled");
    private static final Set<String> FLOW_SUCCESS_RESULTS = Set.of("SUCCESS", "ACCEPTED");
    private static final Set<String> OUTCOME_REASONS = Set.of(
            "DEPENDENCY_UNAVAILABLE", "OUT_OF_SCOPE", "UNABLE_TO_ANSWER", "UPSTREAM_ERROR", "REROUTE_EXHAUSTED", "BUSINESS_REJECTED");
    private static final Set<String> ACTION_TYPES = Set.of("open", "primary_action", "secondary_action");

    private PublicBusinessEventValidator() {
    }

    public static boolean isKnownEventType(String eventType) {
        return eventType != null && EVENT_TYPES.contains(BusinessEventNames.canonical(eventType));
    }

    public static String validate(BusinessEventIngestRequest req) {
        if (req == null) return "request is required";
        if (blank(req.getEventId()) || req.getEventId().length() > 128) {
            return "event_id is required and must be at most 128 characters";
        }
        if (blank(req.getEventType()) || !EVENT_TYPES.contains(req.getEventType())) {
            return "invalid event_type";
        }
        String lengthError = lengthError(req);
        if (lengthError != null) return lengthError;
        String eventType = req.getEventType();
        if ("mbank_card_click".equals(eventType) && blank(req.getCardType())) {
            return "mbank_card_click requires card_type";
        }
        if ("mbank_human_click".equals(eventType) && blank(req.getSource())) {
            return "mbank_human_click requires source";
        }
        if ("mbank_page_view".equals(eventType) && blank(req.getPage())) {
            return "mbank_page_view requires page";
        }
        if (Set.of("mbank_session_start", "mbank_session_complete", "mbank_online_heartbeat",
                "mbank_question_submit").contains(eventType) && blank(req.getSessionId())) {
            return eventType + " requires session_id";
        }
        if ("mbank_turn_client_timing".equals(eventType)
                && (req.getDurationMs() == null || req.getDurationMs() < 0
                || req.getDurationMs() > 3_600_000 || !TIMING_RESULTS.contains(req.getResult()))) {
            return "mbank_turn_client_timing requires bounded duration_ms and valid result";
        }
        if ("mbank_answer_presented".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getAnswerId())
                || blank(req.getAnswerStatus()))) {
            return "mbank_answer_presented requires correlated answer fields";
        }
        if (Set.of("mbank_suggestion_impression", "mbank_suggestion_click").contains(eventType)
                && (blank(req.getSessionId()) || blank(req.getSuggestionId()) || blank(req.getPage()))) {
            return eventType + " requires correlated suggestion fields";
        }
        if ("mbank_suggestion_impression".equals(eventType) && blank(req.getExposureId())) {
            return "mbank_suggestion_impression requires exposure_id";
        }
        if ("mbank_turn_outcome".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getResult()))) {
            return "mbank_turn_outcome requires correlated outcome fields";
        }
        if ("mbank_turn_outcome".equals(eventType)
                && ("fallback".equalsIgnoreCase(req.getResult()) || "error".equalsIgnoreCase(req.getResult()))
                && !OUTCOME_REASONS.contains(req.getOutcomeReason())) {
            return "fallback/error turn outcome requires controlled outcome_reason";
        }
        if ("mbank_result_card_impression".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getSearchId())
                || blank(req.getCardId()) || blank(req.getExposureId()) || blank(req.getCardType())
                || req.getPosition() == null || req.getPosition() < 0)) {
            return "mbank_result_card_impression requires correlated card exposure fields";
        }
        if ("mbank_result_card_click".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getSearchId())
                || blank(req.getCardId()) || blank(req.getExposureId()) || blank(req.getCardType())
                || !ACTION_TYPES.contains(req.getActionType()))) {
            return "mbank_result_card_click requires correlated card click fields";
        }
        if ("mbank_business_flow_started".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getFlowId())
                || blank(req.getCardId()) || blank(req.getBusinessType()) || blank(req.getUserId()))) {
            return "mbank_business_flow_started requires correlated flow fields";
        }
        if ("mbank_business_flow_completed".equals(eventType)
                && (blank(req.getSessionId()) || blank(req.getTurnId()) || blank(req.getFlowId())
                || blank(req.getBusinessType()) || !FLOW_SUCCESS_RESULTS.contains(req.getResult()))) {
            return "mbank_business_flow_completed requires SUCCESS or ACCEPTED result";
        }
        return null;
    }

    private static String lengthError(BusinessEventIngestRequest req) {
        List<String[]> fields = List.of(
                new String[]{"session_id", req.getSessionId(), "128"},
                new String[]{"trace_id", req.getTraceId(), "128"},
                new String[]{"user_id", req.getUserId(), "128"},
                new String[]{"agent", req.getAgent(), "128"},
                new String[]{"event_type", req.getEventType(), "64"},
                new String[]{"card_type", req.getCardType(), "128"},
                new String[]{"source", req.getSource(), "128"},
                new String[]{"channel", req.getChannel(), "64"},
                new String[]{"page", req.getPage(), "128"},
                new String[]{"result", req.getResult(), "64"},
                new String[]{"app_version", req.getAppVersion(), "64"},
                new String[]{"endpoint", req.getEndpoint(), "256"},
                new String[]{"turn_id", req.getTurnId(), "128"},
                new String[]{"answer_id", req.getAnswerId(), "128"},
                new String[]{"intent", req.getIntent(), "128"},
                new String[]{"answer_status", req.getAnswerStatus(), "64"},
                new String[]{"suggestion_id", req.getSuggestionId(), "128"},
                new String[]{"exposure_id", req.getExposureId(), "128"},
                new String[]{"search_id", req.getSearchId(), "128"},
                new String[]{"card_id", req.getCardId(), "128"},
                new String[]{"flow_id", req.getFlowId(), "128"},
                new String[]{"business_type", req.getBusinessType(), "128"},
                new String[]{"action_type", req.getActionType(), "64"},
                new String[]{"outcome_reason", req.getOutcomeReason(), "64"},
                new String[]{"ts", req.getTs(), "64"});
        for (String[] field : fields) {
            if (field[1] != null && field[1].length() > Integer.parseInt(field[2])) {
                return field[0] + " is too long";
            }
        }
        return null;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
