package com.observability.session;

import com.observability.ingest.BusinessResultProjectionValidator;
import com.observability.ingest.DemoSystemRegistrar;
import com.observability.ingest.IngestMaskingPolicy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Wire contract for a completed Spring request with one DEMO transfer receipt. */
public final class SpringTransferSessionReceipt {
    public static final String VERSION = "1.3";
    private static final String PRODUCER = "mobile-ai-bank-agent";
    private static final String OPERATION_PREFIX = "spring-transfer-op:";
    private static final String CALL_PREFIX = "spring-transfer-call:";
    private static final Set<String> ENVELOPE_FIELDS = Set.of("schema_version", "event_id", "event_type",
            "occurred_at", "producer", "session_id", "turn_id", "sequence", "trace_id", "graph_run_id",
            "resume_of_graph_run_id", "graph_id", "status", "payload_ref", "safe_projection");
    private static final Set<String> PROJECTION_FIELDS = Set.of(
            "attempt_id", "attempt_tokens_measured", "tokens", "duration_ms", "intent", "agent_path",
            "confidence", "rerouted", "channel", "business_result_state", "business_result");
    private static final Set<String> OPERATION_FIELDS = Set.of("operation_id", "tool_call_id", "attempt",
            "tool_name", "outcome", "result_code", "code_source", "receipt_kind", "receipt",
            "result_returned_at_utc");
    private static final Set<String> RECEIPT_FIELDS = Set.of("amount", "currency", "transferId");

    private SpringTransferSessionReceipt() {}

    static boolean isSource(String version, String producer, String eventType) {
        return VERSION.equals(version) && PRODUCER.equals(producer) && "TURN_COMPLETED".equals(eventType);
    }

    public static boolean allowsEnvelopeFields(Set<String> fields) {
        return ENVELOPE_FIELDS.containsAll(fields);
    }

    public static boolean isSource(SessionFactEvent fact) {
        return DemoSystemRegistrar.DEMO_SYSTEM_KEY.equals(fact.getSystemKey())
                && isSource(fact.getSchemaVersion(), fact.getProducer(), fact.getEventType())
                && "COMPLETED".equals(fact.getStatus());
    }

    static String validate(SessionEventIngestRequest request) {
        if (!isSource(request.schemaVersion(), request.producer(), request.eventType())
                || !"COMPLETED".equals(request.status())) {
            return "SPRING_TRANSFER_TERMINAL_INVALID";
        }
        if (!request.eventId().matches("[0-9a-f]{64}")) return "EVENT_ID_INVALID";
        if (request.traceId() == null || request.traceId().isBlank()) return "TRACE_ID_REQUIRED";
        if (request.payloadRef() != null || request.graphRunId() != null || request.resumeOfGraphRunId() != null
                || (request.graphId() != null && !"bank.transfer".equals(request.graphId()))) {
            return "SPRING_TRANSFER_ENVELOPE_FIELD_NOT_ALLOWED";
        }
        try {
            validateProjection(request.safeProjection());
        } catch (IllegalArgumentException invalid) {
            return invalid.getMessage();
        }
        return null;
    }

    public static Map<String, Object> validateProjection(Map<String, Object> projection) {
        if (!PROJECTION_FIELDS.containsAll(projection.keySet())) {
            throw new IllegalArgumentException("SAFE_PROJECTION_FIELD_NOT_ALLOWED");
        }
        if (!SessionRequestAttempt.validId(projection.get(SessionRequestAttempt.ID_FIELD))) {
            throw new IllegalArgumentException("ATTEMPT_ID_INVALID");
        }
        Map<String, Object> business = BusinessResultProjectionValidator.validateEnvelope(projection);
        if (business == null || !"DEMO".equals(business.get("scope")) || !"COMPLETED".equals(business.get("summary"))
                || !(business.get("operations") instanceof List<?> operations) || operations.size() != 1
                || !(operations.get(0) instanceof Map<?, ?> operation) || !exactTransfer(operation)) {
            throw new IllegalArgumentException("SPRING_TRANSFER_RECEIPT_REQUIRED");
        }
        return business;
    }

    private static boolean exactTransfer(Map<?, ?> operation) {
        if (!OPERATION_FIELDS.equals(operation.keySet()) || !Integer.valueOf(1).equals(operation.get("attempt"))
                || !"execute_transfer".equals(operation.get("tool_name")) || !"COMPLETED".equals(operation.get("outcome"))
                || !"COMPLETED".equals(operation.get("result_code")) || !"TOOL_STATUS".equals(operation.get("code_source"))
                || !"DEMO_SIMULATION_RESULT".equals(operation.get("receipt_kind"))
                || !(operation.get("receipt") instanceof Map<?, ?> receipt) || !RECEIPT_FIELDS.equals(receipt.keySet())
                || !"CNY".equals(receipt.get("currency")) || !(receipt.get("amount") instanceof Number amount)
                || new BigDecimal(amount.toString()).signum() <= 0
                || !(receipt.get("transferId") instanceof String transferId)
                || !transferId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || IngestMaskingPolicy.wouldMaskText(transferId)) {
            return false;
        }
        String operationId = (String) operation.get("operation_id");
        if (!operationId.startsWith(OPERATION_PREFIX)) return false;
        String invocationId = operationId.substring(OPERATION_PREFIX.length());
        return SessionRequestAttempt.validId(invocationId)
                && (CALL_PREFIX + invocationId).equals(operation.get("tool_call_id"));
    }
}
