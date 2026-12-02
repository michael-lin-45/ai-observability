package com.observability.session;

import com.observability.ingest.BusinessResultProjectionValidator;

import java.util.List;
import java.util.Map;

/** Wire contract for a completed Spring request with one governed product explanation. */
public final class SpringProductSessionReceipt {
    public static final String VERSION = "1.2";
    private static final String PRODUCER = "mobile-ai-bank-agent";
    private static final String PRODUCT_RECEIPT = "DEMO_PRODUCT_EXPLANATION_RESULT_V1";

    private SpringProductSessionReceipt() {}

    public static boolean isSource(String version, String producer, String eventType) {
        return VERSION.equals(version) && PRODUCER.equals(producer) && "TURN_COMPLETED".equals(eventType);
    }

    static String validate(SessionEventIngestRequest request) {
        if (!isSource(request.schemaVersion(), request.producer(), request.eventType())
                || !"COMPLETED".equals(request.status())) {
            return "SPRING_PRODUCT_TERMINAL_INVALID";
        }
        if (!request.eventId().matches("[0-9a-f]{64}")) return "EVENT_ID_INVALID";
        if (request.traceId() == null || request.traceId().isBlank()) return "TRACE_ID_REQUIRED";
        if (!SessionRequestAttempt.validId(request.safeProjection().get(SessionRequestAttempt.ID_FIELD))) {
            return "ATTEMPT_ID_INVALID";
        }
        try {
            Map<String, Object> business = BusinessResultProjectionValidator.validateEnvelope(request.safeProjection());
            if (business == null || !"DEMO".equals(business.get("scope"))
                    || !"COMPLETED".equals(business.get("summary"))
                    || !(business.get("operations") instanceof List<?> operations) || operations.size() != 1
                    || !(operations.get(0) instanceof Map<?, ?> operation)
                    || !PRODUCT_RECEIPT.equals(operation.get("receipt_kind"))) {
                return "SPRING_PRODUCT_RECEIPT_REQUIRED";
            }
        } catch (IllegalArgumentException invalid) {
            return invalid.getMessage();
        }
        return null;
    }
}
