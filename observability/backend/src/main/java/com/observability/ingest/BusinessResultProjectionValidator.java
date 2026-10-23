package com.observability.ingest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Canonical receiver-side validator for the nested business_result projection.
 *
 * <p>It mirrors the runtime projection contract: AVAILABLE requires a scope and at
 * least one operation with a codeSource; WAITING_SOURCE requires a controlled reason
 * and no operations. Unknown fields, oversize values and excessive depth are refused
 * instead of being dropped or turned into WAITING_SOURCE.</p>
 */
public final class BusinessResultProjectionValidator {

    public static final int MAX_OPERATIONS = 20;
    public static final int MAX_DEPTH = 4;
    public static final int MAX_STRING = 512;
    public static final int MAX_RECEIPT_NODES = 256;

    private static final Set<String> TOP = Set.of("scope", "summary", "state", "reason", "operations");
    private static final Set<String> OPERATION = Set.of("operationId", "toolCallId", "toolName",
            "attempt", "outcome", "resultCode", "codeSource", "confirmationDecision",
            "confirmationWaitMs", "receiptKind", "receipt");
    private static final Set<String> STATES = Set.of("AVAILABLE", "WAITING_SOURCE");
    private static final Set<String> REASONS = Set.of("NO_EXTENSION", "SIGNATURE_INVALID",
            "BINDING_INVALID", "UNSUPPORTED_VERSION", "INVALID_EXTENSION");

    private BusinessResultProjectionValidator() {
    }

    /** @return a canonical copy; throws IllegalArgumentException with a controlled code */
    public static Map<String, Object> validate(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) throw invalid();
        requireAllowed(map, TOP);
        String state = text(map.get("state"), true);
        if (!STATES.contains(state)) throw invalid();
        String scope = optionalText(map.get("scope"));
        String summary = optionalText(map.get("summary"));
        String reason = optionalText(map.get("reason"));
        List<Map<String, Object>> operations = operations(map.get("operations"));
        if ("WAITING_SOURCE".equals(state)) {
            if (reason == null || !REASONS.contains(reason)) throw invalid();
            if (!operations.isEmpty()) throw invalid();
        } else {
            if (reason != null || scope == null || operations.isEmpty()) throw invalid();
            for (Map<String, Object> operation : operations) {
                if (optionalText(operation.get("codeSource")) == null) throw invalid();
            }
        }
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("state", state);
        if (scope != null) canonical.put("scope", scope);
        if (summary != null) canonical.put("summary", summary);
        if (reason != null) canonical.put("reason", reason);
        canonical.put("operations", operations);
        return canonical;
    }

    private static List<Map<String, Object>> operations(Object raw) {
        if (!(raw instanceof List<?> list)) throw invalid();
        if (list.size() > MAX_OPERATIONS) throw new IllegalArgumentException("BUSINESS_RESULT_TOO_LARGE");
        List<Map<String, Object>> operations = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) throw invalid();
            requireAllowed(map, OPERATION);
            Map<String, Object> operation = new LinkedHashMap<>();
            for (String key : OPERATION) {
                if (!map.containsKey(key)) continue;
                Object value = map.get(key);
                if ("receipt".equals(key)) {
                    operation.put(key, receipt(value, 1, new int[] {0}));
                } else if ("attempt".equals(key) || "confirmationWaitMs".equals(key)) {
                    if (!(value instanceof Number number)) throw invalid();
                    operation.put(key, number);
                } else {
                    operation.put(key, text(value, false));
                }
            }
            operations.add(operation);
        }
        return operations;
    }

    private static Object receipt(Object raw, int depth, int[] nodes) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("BUSINESS_RESULT_TOO_LARGE");
        if (++nodes[0] > MAX_RECEIPT_NODES) throw new IllegalArgumentException("BUSINESS_RESULT_TOO_LARGE");
        if (raw instanceof String string) {
            if (string.length() > MAX_STRING) throw new IllegalArgumentException("BUSINESS_RESULT_TOO_LARGE");
            return string;
        }
        if (raw instanceof Number || raw instanceof Boolean) return raw;
        if (raw instanceof List<?> list) {
            List<Object> values = new ArrayList<>();
            for (Object item : list) values.add(receipt(item, depth + 1, nodes));
            return values;
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                String key = text(entry.getKey(), true);
                values.put(key, receipt(entry.getValue(), depth + 1, nodes));
            }
            return values;
        }
        throw invalid();
    }

    private static void requireAllowed(Map<?, ?> map, Set<String> allowed) {
        for (Object key : map.keySet()) {
            if (!(key instanceof String name) || !allowed.contains(name)) throw invalid();
        }
    }

    private static String text(Object value, boolean required) {
        if (value == null) {
            if (required) throw invalid();
            return null;
        }
        if (!(value instanceof String text) || text.isBlank() || text.length() > MAX_STRING) throw invalid();
        return text;
    }

    private static String optionalText(Object value) {
        if (value == null) return null;
        if (!(value instanceof String text) || text.length() > MAX_STRING) throw invalid();
        return text;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("BUSINESS_RESULT_INVALID");
    }
}
