package com.observability.repository;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.observability.ingest.BankInputExecutionIdentity;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.regex.Pattern;

/** Versioned query projection. Preserves the legacy SQL/UTF-16 vocabulary, not JSON inference. */
public final class SpanBusinessCandidate {
    private SpanBusinessCandidate() {}
    public static final String TRUSTED_ENTRY_OPERATION = "workflow.input";
    public static final String ONE = "[\\x{0}-\\x{FFFF}]";
    public static final String PATTERN = "\"gen" + ONE + "ai[.](span[.]type|operation[.]name)\":\""
            + "(model|llm|chat|generate" + ONE + "content|text" + ONE
            + "completion|tool|execute" + ONE + "tool|agent|invoke" + ONE + "agent|chain)\""
            + "|\"gen" + ONE + "ai[.]tool[.]name\":\"."
            + "|\"ai[.]span[.]kind\":\""
            + "(GRAPH" + ONE + "RUN|GRAPH" + ONE + "NODE|AGENT|GEN"
            + ONE + "AI|RAG|MCP|SKILL|TOOL|BUSINESS" + ONE + "NODE|SPRING"
            + ONE + "AI" + ONE + "CALL|LLM" + ONE + "CALL|BUSINESS" + ONE + "RUN)\"";
    public static final String SEMANTIC_SQL = "CASE WHEN attributes LIKE '%ai.%' THEN REGEXP_LIKE(attributes, '"
            + PATTERN + "', 'n') ELSE FALSE END";
    public static final String UNIQUE_ROOT_SQL = "NOT EXISTS (SELECT 1 FROM spans s2 WHERE s2.trace_id = spans.trace_id "
            + "AND s2.system_key = spans.system_key "
            + "AND s2.span_id <> spans.span_id "
            + "AND (s2.parent_span_id IS NULL OR s2.parent_span_id = '' OR s2.parent_span_id = '0000000000000000'))";
    public static final String TRUSTED_ENTRY_ROOT_SQL = "(system_key = '" + BankInputExecutionIdentity.SYSTEM + "' "
            + "AND operation_name = '" + TRUSTED_ENTRY_OPERATION + "' "
            + "AND (parent_span_id IS NULL OR parent_span_id = '' OR parent_span_id = '0000000000000000') "
            + "AND attributes LIKE '%\"bank.input.execution.source_mode\":\"" + BankInputExecutionIdentity.MODE + "\"%' "
            + "AND attributes LIKE '%\"bank.input.execution.version\":\"1\"%' "
            + "AND attributes LIKE '%\"bank.input.execution.id\":\"%' "
            + "AND (attributes LIKE '%\"session.id\":\"%' OR attributes LIKE '%\"session_id\":\"%' "
            + "OR attributes LIKE '%\"openjiuwen.session_id\":\"%' OR attributes LIKE '%\"sessionId\":\"%' "
            + "OR attributes LIKE '%\"conversation_id\":\"%') "
            + "AND (attributes LIKE '%\"input.turn.id\":\"%' OR attributes LIKE '%\"turn.id\":\"%') "
            + "AND " + UNIQUE_ROOT_SQL + ")";
    public static final String LEGACY_NON_TRUSTED_SQL = "operation_name LIKE 'L0%' OR operation_name LIKE 'L1%' "
            + "OR operation_name LIKE 'L2%' OR operation_name LIKE 'llm:%' "
            + "OR operation_name LIKE '%-LLM:%' OR operation_name LIKE '%-llm:%' "
            + "OR operation_name LIKE '%DomainRouter%' OR operation_name LIKE '%ContextRouter%' "
            + "OR operation_name LIKE '%SubGraphRouter%' OR operation_name LIKE '%ChatService%' "
            + "OR operation_name LIKE 'agent.graph.%' OR operation_name LIKE 'agent.router%' "
            + "OR " + SEMANTIC_SQL;
    public static final String LEGACY_SQL = LEGACY_NON_TRUSTED_SQL
            + " OR " + TRUSTED_ENTRY_ROOT_SQL;
    public static final String SCOPED_LEGACY_ROWS = "SELECT trace_id,start_time FROM spans WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND (" + LEGACY_SQL + ")";
    // Both indexes may have equal estimated costs in H2; the system-leading IN path scans false rows.
    public static final String PROJECTED_ROWS = "SELECT trace_id,start_time FROM spans USE INDEX (idx_spans_candidate_system_time_trace) WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND business_candidate_v1=TRUE "
            + "AND (operation_name IS NULL OR operation_name <> '" + TRUSTED_ENTRY_OPERATION + "' OR " + UNIQUE_ROOT_SQL + ") UNION ALL "
            + "SELECT trace_id,start_time FROM spans USE INDEX (idx_spans_candidate_system_time_trace) WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND business_candidate_v1 IS NULL AND (" + LEGACY_SQL + ")";
    private static final Pattern SEMANTIC = Pattern.compile(PATTERN, Pattern.DOTALL);
    private static final List<String> PREFIXES = List.of("L0", "L1", "L2", "llm:", "agent.graph.", "agent.router");
    private static final List<String> FRAGMENTS = List.of("-LLM:", "-llm:", "DomainRouter", "ContextRouter", "SubGraphRouter", "ChatService");
    private static final ObjectMapper STRICT_JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    public record TrustedEntryRoot(String executionId, String sessionId, String turnId, String requestId) {}

    public static boolean isRootParent(String parentSpanId) {
        return parentSpanId == null || parentSpanId.isBlank()
                || parentSpanId.chars().allMatch(c -> c == '0');
    }

    public static boolean matches(String operation, String attributes) {
        if (operation != null && (PREFIXES.stream().anyMatch(operation::startsWith)
                || FRAGMENTS.stream().anyMatch(operation::contains))) return true;
        return attributes != null && attributes.contains("ai.") && SEMANTIC.matcher(attributes).find();
    }

    public static boolean matches(String systemKey, String parentSpanId, String operation, String attributes) {
        if (matches(operation, attributes)) return true;
        return parseTrustedEntryRoot(systemKey, parentSpanId, operation, attributes) != null;
    }

    /**
     * Narrow trusted business entry root predicate (D8):
     * requires registered bank systemKey, exact operation workflow.input, true root span,
     * complete BankInputExecutionIdentity group, non-conflicting producer/system attributes,
     * and consistent non-blank session/turn ownership (plus consistent optional request id).
     */
    public static TrustedEntryRoot parseTrustedEntryRoot(String systemKey, String parentSpanId,
                                                         String operation, String attributes) {
        if (!BankInputExecutionIdentity.SYSTEM.equals(systemKey)
                || !TRUSTED_ENTRY_OPERATION.equals(operation)
                || !isRootParent(parentSpanId)
                || attributes == null || !attributes.contains("bank.input.execution.")) {
            return null;
        }
        try {
            JsonNode root = STRICT_JSON.readTree(attributes);
            if (root == null || !root.isObject()) return null;
            var reserved = new LinkedHashMap<String, Object>();
            root.fields().forEachRemaining(e -> {
                if (BankInputExecutionIdentity.reserved(e.getKey(), false)) {
                    reserved.put(e.getKey(), e.getValue().isTextual() ? e.getValue().textValue() : e.getValue());
                }
            });
            BankInputExecutionIdentity.Group group = BankInputExecutionIdentity.group(reserved, false);
            if (group == null) return null;

            String attrSystem = consistentText(root, "system.key", "system_key");
            if (attrSystem != null && !BankInputExecutionIdentity.SYSTEM.equals(attrSystem)) return null;
            String attrProducer = consistentText(root, "producer.id", "obs.producer", "producer");
            if (attrProducer != null && !BankInputExecutionIdentity.PRODUCER.equals(attrProducer)) return null;

            String sessionId = consistentText(root, "session.id", "session_id", "openjiuwen.session_id", "sessionId", "conversation_id");
            String turnId = consistentText(root, "input.turn.id", "turn.id");
            if (sessionId == null || turnId == null) return null;
            String requestId = consistentText(root, "input.request.id", "request.id");
            return new TrustedEntryRoot(group.id(), sessionId, turnId, requestId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String consistentText(JsonNode node, String... keys) {
        String found = null;
        for (String key : keys) {
            if (!node.has(key)) continue;
            JsonNode val = node.get(key);
            if (val == null || !val.isTextual()) throw new IllegalArgumentException("non-textual");
            String text = val.textValue();
            if (text == null || text.isBlank()) throw new IllegalArgumentException("blank");
            if (found != null && !found.equals(text)) throw new IllegalArgumentException("conflict");
            found = text;
        }
        return found;
    }
}
