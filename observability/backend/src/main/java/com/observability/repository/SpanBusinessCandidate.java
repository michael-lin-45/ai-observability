package com.observability.repository;

import java.util.List;
import java.util.regex.Pattern;

/** Versioned query projection. Preserves the legacy SQL/UTF-16 vocabulary, not JSON inference. */
public final class SpanBusinessCandidate {
    private SpanBusinessCandidate() {}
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
    public static final String LEGACY_SQL = "operation_name LIKE 'L0%' OR operation_name LIKE 'L1%' "
            + "OR operation_name LIKE 'L2%' OR operation_name LIKE 'llm:%' "
            + "OR operation_name LIKE '%-LLM:%' OR operation_name LIKE '%-llm:%' "
            + "OR operation_name LIKE '%DomainRouter%' OR operation_name LIKE '%ContextRouter%' "
            + "OR operation_name LIKE '%SubGraphRouter%' OR operation_name LIKE '%ChatService%' "
            + "OR operation_name LIKE 'agent.graph.%' OR operation_name LIKE 'agent.router%' "
            + "OR " + SEMANTIC_SQL;
    public static final String SCOPED_LEGACY_ROWS = "SELECT trace_id,start_time FROM spans WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND (" + LEGACY_SQL + ")";
    // Both indexes may have equal estimated costs in H2; the system-leading IN path scans false rows.
    public static final String PROJECTED_ROWS = "SELECT trace_id,start_time FROM spans USE INDEX (idx_spans_candidate_system_time_trace) WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND business_candidate_v1=TRUE UNION ALL "
            + "SELECT trace_id,start_time FROM spans USE INDEX (idx_spans_candidate_system_time_trace) WHERE start_time >= :from "
            + "AND system_key IN (:systemKeys) AND business_candidate_v1 IS NULL AND (" + LEGACY_SQL + ")";
    private static final Pattern SEMANTIC = Pattern.compile(PATTERN, Pattern.DOTALL);
    private static final List<String> PREFIXES = List.of("L0", "L1", "L2", "llm:", "agent.graph.", "agent.router");
    private static final List<String> FRAGMENTS = List.of("-LLM:", "-llm:", "DomainRouter", "ContextRouter", "SubGraphRouter", "ChatService");

    public static boolean matches(String operation, String attributes) {
        if (operation != null && (PREFIXES.stream().anyMatch(operation::startsWith)
                || FRAGMENTS.stream().anyMatch(operation::contains))) return true;
        return attributes != null && attributes.contains("ai.") && SEMANTIC.matcher(attributes).find();
    }
}
