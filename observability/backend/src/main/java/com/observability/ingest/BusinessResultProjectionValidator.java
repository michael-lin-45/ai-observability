package com.observability.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Receiver-side validator for the approved 79 §7.1 wire contract.
 *
 * <p>Wire shape: schema_version=1, snake_case operation fields, outer
 * business_result_state/business_result_reason scalars. Limits: 16 attempts,
 * 24KiB object, 64KiB event, ids <=128, code/tool_name <=64. Receipts are a
 * closed whitelist per receipt_kind and every number is finite.</p>
 */
public final class BusinessResultProjectionValidator {

    public static final int MAX_OPERATIONS = 16;
    public static final int MAX_OBJECT_BYTES = 24 * 1024;
    public static final int MAX_EVENT_BYTES = 64 * 1024;
    public static final int MAX_ID = 128;
    public static final int MAX_CODE = 64;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    private static final Set<String> TOP = Set.of("schema_version", "scope", "summary", "operations");
    private static final Set<String> OP = Set.of("operation_id", "tool_call_id", "attempt", "tool_name",
            "outcome", "result_code", "code_source", "receipt_kind", "receipt", "confirmation_wait_ms",
            "confirmation_decision", "result_returned_at_utc");
    private static final Set<String> OUTCOMES = Set.of("COMPLETED", "FAILED", "CANCELLED");
    private static final Set<String> SUMMARY = Set.of("COMPLETED", "FAILED", "CANCELLED", "MIXED");
    private static final Set<String> CODE_SOURCES = Set.of("TOOL_STATUS", "TOOL_CODE",
            "REMOTE_ERROR_CODE", "CONFIRMATION_STATUS");
    private static final Set<String> RECEIPT_KINDS = Set.of("DEMO_QUERY_RESULT", "DEMO_SIMULATION_RESULT",
            "DEMO_RECOMMENDATION_RESULT_V1", "DEMO_PRODUCT_EXPLANATION_RESULT_V1");
    private static final Set<String> QUERY_RECEIPT = Set.of("balance", "currency");
    private static final Set<String> SIMULATION_RECEIPT = Set.of("amount", "currency", "transferId", "purchaseId");
    private static final Set<String> PRODUCT_EXPLANATION_RECEIPT = Set.of("product_code", "document_id", "source_version");
    private static final Set<String> STATES = Set.of("AVAILABLE", "WAITING_SOURCE");
    private static final Set<String> REASONS = Set.of("NO_EXTENSION", "SIGNATURE_INVALID",
            "BINDING_INVALID", "UNSUPPORTED_VERSION", "INVALID_EXTENSION", "NOT_ENABLED", "UNSUPPORTED_RECEIPT_KIND");

    private BusinessResultProjectionValidator() {
    }

    /** @return canonical object; throws IllegalArgumentException with a controlled code */
    public static Map<String, Object> validate(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) throw invalid();
        if (!"1".equals(map.get("schema_version"))) throw invalid();
        requireAllowed(map, TOP);
        String scope = text(map.get("scope"), MAX_CODE, true);
        if (!"DEMO".equals(scope) && !"LIVE".equals(scope)) throw invalid();
        String summary = text(map.get("summary"), MAX_CODE, true);
        if (!SUMMARY.contains(summary)) throw invalid();
        if (!(map.get("operations") instanceof List<?> list)) throw invalid();
        if (list.isEmpty() || list.size() > MAX_OPERATIONS) throw tooLarge();

        Set<String> identities = new HashSet<>();
        List<Map<String, Object>> operations = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> operation)) throw invalid();
            requireAllowed(operation, OP);
            String operationId = text(operation.get("operation_id"), MAX_ID, true);
            String toolCallId = text(operation.get("tool_call_id"), MAX_ID, true);
            String toolName = text(operation.get("tool_name"), MAX_CODE, true);
            String outcome = text(operation.get("outcome"), MAX_CODE, true);
            if (!OUTCOMES.contains(outcome)) throw invalid();
            String resultCode = text(operation.get("result_code"), MAX_CODE, true);
            String codeSource = text(operation.get("code_source"), MAX_CODE, true);
            if (!CODE_SOURCES.contains(codeSource)) throw invalid();
            if ("TOOL_STATUS".equals(codeSource)
                    && (!"COMPLETED".equals(outcome) || !"COMPLETED".equals(resultCode))) throw invalid();
            if (("TOOL_CODE".equals(codeSource) || "REMOTE_ERROR_CODE".equals(codeSource))
                    && (!"FAILED".equals(outcome) || "0".equals(resultCode))) throw invalid();
            if ("CONFIRMATION_STATUS".equals(codeSource)
                    && (!"CANCELLED".equals(outcome) || !"CANCELLED".equals(resultCode))) throw invalid();
            int attempt = positiveInt(operation.get("attempt"));
            if (!identities.add(operationId + "\u0000" + attempt)) throw invalid();

            Map<String, Object> canonical = new LinkedHashMap<>();
            canonical.put("operation_id", operationId);
            canonical.put("tool_call_id", toolCallId);
            canonical.put("attempt", attempt);
            canonical.put("tool_name", toolName);
            canonical.put("outcome", outcome);
            canonical.put("result_code", resultCode);
            canonical.put("code_source", codeSource);
            if (operation.containsKey("result_returned_at_utc")) {
                String rawReturnedAt = text(operation.get("result_returned_at_utc"), 64, true);
                try {
                    canonical.put("result_returned_at_utc", Instant.parse(rawReturnedAt).toString());
                } catch (DateTimeParseException invalidTimestamp) {
                    throw invalid();
                }
            }

            if (operation.containsKey("confirmation_decision")) {
                String decision = text(operation.get("confirmation_decision"), 32, true);
                if (!Set.of("CONFIRMED", "CANCELLED").contains(decision)) throw invalid();
                canonical.put("confirmation_decision", decision);
            }

            if (operation.containsKey("confirmation_wait_ms")) {
                long wait = nonNegativeLong(operation.get("confirmation_wait_ms"));
                canonical.put("confirmation_wait_ms", wait);
            }
            String receiptKind = optionalText(operation.get("receipt_kind"), MAX_CODE);
            if ("TOOL_STATUS".equals(codeSource) && receiptKind == null) throw invalid();
            if (receiptKind != null) {
                if (!RECEIPT_KINDS.contains(receiptKind)) throw new IllegalArgumentException("UNSUPPORTED_RECEIPT_KIND");
                if ("DEMO_RECOMMENDATION_RESULT_V1".equals(receiptKind)
                        && (!"DEMO".equals(scope) || !"recommend_wealth".equals(toolName)
                            || !"TOOL_STATUS".equals(codeSource))) throw invalid();
                if ("DEMO_PRODUCT_EXPLANATION_RESULT_V1".equals(receiptKind)
                        && (!"DEMO".equals(scope) || !"shared_product_knowledge".equals(toolName)
                            || !"TOOL_STATUS".equals(codeSource))) throw invalid();
                if (!"COMPLETED".equals(outcome)) throw invalid();
                if ("recommend_wealth".equals(toolName)
                        && !"DEMO_RECOMMENDATION_RESULT_V1".equals(receiptKind)) throw invalid();
                if ("shared_product_knowledge".equals(toolName) && "TOOL_STATUS".equals(codeSource)
                        && !"DEMO_PRODUCT_EXPLANATION_RESULT_V1".equals(receiptKind)) throw invalid();
                canonical.put("receipt_kind", receiptKind);
                canonical.put("receipt", receipt(receiptKind, operation.get("receipt")));
            } else if (operation.containsKey("receipt")) {
                throw invalid();
            }
            operations.add(canonical);
        }

        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("schema_version", "1");
        canonical.put("scope", scope);
        canonical.put("summary", summary);
        canonical.put("operations", operations);
        try {
            if (JSON.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8).length > MAX_OBJECT_BYTES) {
                throw tooLarge();
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw invalid();
        }
        return canonical;
    }

    /** Validate the outer scalars; returns the object canonical copy or null for WAITING_SOURCE. */
    public static Map<String, Object> validateEnvelope(Map<String, Object> projection) {
        Object stateRaw = projection.get("business_result_state");
        Object reasonRaw = projection.get("business_result_reason");
        Object object = projection.get("business_result");
        if (stateRaw == null) {
            if (reasonRaw != null || object != null) throw invalid();
            return null;
        }
        String state = text(stateRaw, MAX_CODE, true);
        if (!STATES.contains(state)) throw invalid();
        if ("AVAILABLE".equals(state)) {
            if (object == null) throw invalid();
            if (reasonRaw != null) throw invalid();
            return validate(object);
        }
        String reason = text(reasonRaw, MAX_CODE, true);
        if (!REASONS.contains(reason)) throw invalid();
        if (object == null) return null;
        // Partial verified results are allowed; they must still satisfy the object contract.
        validate(object);
        return null;
    }

    private static Map<String, Object> receipt(String kind, Object raw) {
        if (!(raw instanceof Map<?, ?> map)) throw invalid();
        if ("DEMO_PRODUCT_EXPLANATION_RESULT_V1".equals(kind)) {
            if (!map.keySet().equals(PRODUCT_EXPLANATION_RECEIPT)) throw invalid();
            Map<String, Object> canonical = new LinkedHashMap<>();
            for (String key : List.of("product_code", "document_id", "source_version")) {
                canonical.put(key, receiptText(map.get(key)));
            }
            return canonical;
        }
        if ("DEMO_RECOMMENDATION_RESULT_V1".equals(kind)) {
            if (!map.keySet().equals(Set.of("recommendation_count"))) throw invalid();
            Object rawCount = map.get("recommendation_count");
            if (!(rawCount instanceof Number number)) throw invalid();
            int count;
            try { count = new java.math.BigDecimal(number.toString()).intValueExact(); }
            catch (RuntimeException malformed) { throw invalid(); }
            if (count < 0 || count > 32) throw invalid();
            return Map.of("recommendation_count", count);
        }
        Set<String> allowed = "DEMO_QUERY_RESULT".equals(kind) ? QUERY_RECEIPT : SIMULATION_RECEIPT;
        requireAllowed(map, allowed);
        if (!map.containsKey("currency")) throw invalid();
        if ("DEMO_QUERY_RESULT".equals(kind)) {
            if (!map.containsKey("balance")) throw invalid();
        } else if (!map.containsKey("amount")
                || (!map.containsKey("transferId") && !map.containsKey("purchaseId"))) {
            throw invalid();
        }
        Map<String, Object> canonical = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            String key = (String) entry.getKey();
            Object value = entry.getValue();
            if ("currency".equals(key)) {
                String currency = text(value, 8, true);
                if (!"CNY".equals(currency)) throw invalid();
                canonical.put(key, currency);
            } else if ("transferId".equals(key) || "purchaseId".equals(key)) {
                canonical.put(key, text(value, MAX_ID, true));
            } else {
                canonical.put(key, finite(value));
            }
        }
        return canonical;
    }

    private static Object finite(Object value) {
        if (!(value instanceof Number number)) throw invalid();
        if (number instanceof Double d && !Double.isFinite(d)) throw invalid();
        if (number instanceof Float f && !Float.isFinite(f)) throw invalid();
        String text = number.toString();
        if (!NUMBER.matcher(text).matches()) throw invalid();
        try {
            new java.math.BigDecimal(text);
        } catch (NumberFormatException invalid) {
            throw invalid();
        }
        return number;
    }

    private static int positiveInt(Object value) {
        if (!(value instanceof Number number)) throw invalid();
        if (number instanceof Double d && (!Double.isFinite(d) || d != Math.rint(d))) throw invalid();
        if (number instanceof Float f && (!Float.isFinite(f) || f != Math.rint(f))) throw invalid();
        long parsed;
        try {
            parsed = Long.parseLong(number.toString());
        } catch (NumberFormatException failure) {
            throw invalid();
        }
        if (parsed < 1 || parsed > Integer.MAX_VALUE) throw invalid();
        return (int) parsed;
    }

    private static long nonNegativeLong(Object value) {
        if (!(value instanceof Number number)) throw invalid();
        long parsed;
        try {
            parsed = Long.parseLong(number.toString());
        } catch (NumberFormatException failure) {
            throw invalid();
        }
        if (parsed < 0) throw invalid();
        return parsed;
    }

    private static void requireAllowed(Map<?, ?> map, Set<String> allowed) {
        for (Object key : map.keySet()) {
            if (!(key instanceof String name) || !allowed.contains(name)) throw invalid();
        }
    }

    private static String text(Object value, int max, boolean required) {
        if (value == null) {
            if (required) throw invalid();
            return null;
        }
        if (!(value instanceof String text) || text.isBlank() || text.length() > max) throw invalid();
        return text;
    }

    private static String optionalText(Object value, int max) {
        if (value == null) return null;
        return text(value, max, true);
    }

    private static String receiptText(Object value) {
        String text = text(value, MAX_ID, true);
        if (text.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return text;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("BUSINESS_RESULT_INVALID");
    }

    private static IllegalArgumentException tooLarge() {
        return new IllegalArgumentException("BUSINESS_RESULT_TOO_LARGE");
    }
}
