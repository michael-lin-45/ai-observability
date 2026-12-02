package com.observability.session;

import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;

/** Safe request-level fields from the Spring AI bank terminal event. */
public record SessionRequestAttempt(String attemptId, String traceId, String status, Integer tokens) {
    static final String ID_FIELD = "attempt_id";
    static final String TOKENS_MEASURED_FIELD = "attempt_tokens_measured";
    private static final Pattern ATTEMPT_ID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern TRACE_ID = Pattern.compile("[0-9a-fA-F]{32}");

    static boolean isSource(String schema, String producer, String eventType) {
        return SpringProductSessionReceipt.isSource(schema, producer, eventType)
                || SpringTransferSessionReceipt.isSource(schema, producer, eventType)
                || "1.0".equals(schema) && "mobile-ai-bank-agent".equals(producer)
                && ("TURN_COMPLETED".equals(eventType) || "TURN_FAILED".equals(eventType));
    }

    static boolean validId(Object value) {
        return value instanceof String id && ATTEMPT_ID.matcher(id).matches();
    }

    public static SessionRequestAttempt from(SessionFactEvent fact, Map<String, Object> projection) {
        if (projection == null || !isSource(fact.getSchemaVersion(), fact.getProducer(), fact.getEventType())) return null;
        if (SpringTransferSessionReceipt.VERSION.equals(fact.getSchemaVersion())
                && !SpringTransferSessionReceipt.isSource(fact)) return null;
        Object id = projection.get(ID_FIELD);
        if (!validId(id)) return null;
        String trace = fact.getTraceId();
        Integer tokens = projection.get("tokens") instanceof Integer value
                && (value > 0 || (value == 0 && Boolean.TRUE.equals(projection.get(TOKENS_MEASURED_FIELD)))) ? value : null;
        String status = "TURN_FAILED".equals(fact.getEventType()) ? "failed" : switch (
                fact.getStatus() == null ? "" : fact.getStatus().toLowerCase(Locale.ROOT)) {
            case "completed" -> "completed";
            case "waiting" -> "waiting";
            case "cancelled" -> "cancelled";
            default -> "unknown";
        };
        return new SessionRequestAttempt((String) id, trace != null && TRACE_ID.matcher(trace).matches() ? trace : null,
                status, tokens);
    }
}
