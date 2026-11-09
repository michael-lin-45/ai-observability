package com.observability.process;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 过程记录闭集：source_kind / record_kind / channel 组合与 data 白名单（设计 §6.2、§6.4）。
 */
public final class ProcessVocabulary {

    public static final String SCHEMA_VERSION = "1";
    public static final String TEMPLATE_VERSION = "process-summary-v1";
    public static final String RECORD_EVENT_NAME = "obs.process.record.v1";
    public static final String PAYLOAD_KEY = "obs.process.payload";
    public static final String SERVER_METADATA_KEY = "obs.process.server.v1";

    public static final Set<String> CHANNELS = Set.of(
            "SPRING_MODEL", "JIUWEN_MODEL", "SPRING_PLANNER", "SPRING_TOOL", "JIUWEN_RAIL",
            "SPRING_RULE", "JIUWEN_WORKFLOW", "SPRING_GRAPH", "JIUWEN_SOLUTION", "JIUWEN_GATEWAY");

    /** source_kind -> 唯一允许的 record_kind 集合。 */
    public static final Map<String, Set<String>> KINDS_BY_SOURCE = Map.ofEntries(
            Map.entry("MODEL_CALL", Set.of("MODEL_STARTED", "MODEL_COMPLETED", "MODEL_FAILED", "MODEL_CANCELLED")),
            Map.entry("MODEL_STAGE", Set.of("REASONING_OBSERVED")),
            Map.entry("DECLARED_PLAN", Set.of("PLAN_DECLARED")),
            Map.entry("TOOL_EXECUTION", Set.of("TOOL_STARTED", "TOOL_COMPLETED", "TOOL_FAILED")),
            Map.entry("RULE_RESULT", Set.of("RULE_EVALUATED")),
            Map.entry("MODEL_EXPLANATION", Set.of("EXPLANATION_PUBLISHED")),
            Map.entry("RUNTIME_STEP", Set.of("STEP_STARTED", "STEP_COMPLETED", "STEP_FAILED", "STEP_WAITING")),
            Map.entry("PRESENTATION_SUMMARY", Set.of("PRESENTATION_OBSERVED")),
            Map.entry("PRESENTATION_MIRROR", Set.of("REASONING_MIRROR_OBSERVED")));

    /** source_kind -> 允许来源 channel。 */
    public static final Map<String, Set<String>> CHANNELS_BY_SOURCE = Map.ofEntries(
            Map.entry("MODEL_CALL", Set.of("SPRING_MODEL", "JIUWEN_MODEL")),
            Map.entry("MODEL_STAGE", Set.of("SPRING_MODEL", "JIUWEN_MODEL")),
            Map.entry("DECLARED_PLAN", Set.of("SPRING_PLANNER")),
            Map.entry("TOOL_EXECUTION", Set.of("SPRING_TOOL", "JIUWEN_RAIL")),
            Map.entry("RULE_RESULT", Set.of("SPRING_RULE", "JIUWEN_WORKFLOW")),
            Map.entry("MODEL_EXPLANATION", Set.of("SPRING_MODEL", "JIUWEN_MODEL")),
            Map.entry("RUNTIME_STEP", Set.of("SPRING_GRAPH", "JIUWEN_WORKFLOW")),
            Map.entry("PRESENTATION_SUMMARY", Set.of("JIUWEN_SOLUTION")),
            Map.entry("PRESENTATION_MIRROR", Set.of("JIUWEN_GATEWAY")));

    /** record_kind -> summary_code。 */
    public static final Map<String, String> SUMMARY_BY_KIND = Map.ofEntries(
            Map.entry("MODEL_STARTED", "MODEL_STARTED"),
            Map.entry("MODEL_COMPLETED", "MODEL_COMPLETED"),
            Map.entry("MODEL_FAILED", "MODEL_FAILED"),
            Map.entry("MODEL_CANCELLED", "MODEL_CANCELLED"),
            Map.entry("REASONING_OBSERVED", "INDEPENDENT_REASONING_OBSERVED"),
            Map.entry("PLAN_DECLARED", "PUBLIC_PLAN_DECLARED"),
            Map.entry("TOOL_STARTED", "TOOL_STARTED"),
            Map.entry("TOOL_COMPLETED", "TOOL_COMPLETED"),
            Map.entry("TOOL_FAILED", "TOOL_FAILED"),
            Map.entry("RULE_EVALUATED", "RULE_EVALUATED"),
            Map.entry("EXPLANATION_PUBLISHED", "PUBLIC_EXPLANATION"),
            Map.entry("STEP_STARTED", "STEP_STARTED"),
            Map.entry("STEP_COMPLETED", "STEP_COMPLETED"),
            Map.entry("STEP_FAILED", "STEP_FAILED"),
            Map.entry("STEP_WAITING", "STEP_WAITING"),
            Map.entry("PRESENTATION_OBSERVED", "TURN_PRESENTATION_OBSERVED"),
            Map.entry("REASONING_MIRROR_OBSERVED", "GATEWAY_REASONING_MIRROR"));

    /** record_kind -> data 白名单键。 */
    public static final Map<String, Set<String>> DATA_KEYS_BY_KIND = Map.ofEntries(
            Map.entry("MODEL_STARTED", Set.of("name")),
            Map.entry("MODEL_COMPLETED", Set.of("name")),
            Map.entry("MODEL_FAILED", Set.of("name")),
            Map.entry("MODEL_CANCELLED", Set.of("name")),
            Map.entry("REASONING_OBSERVED", Set.of("observed_fragments", "first_offset_ms", "last_offset_ms",
                    "content_state", "content_source", "content_text", "content_sha256", "content_redaction_version")),
            Map.entry("PLAN_DECLARED", Set.of("step_id", "intent", "public_label")),
            Map.entry("TOOL_STARTED", Set.of("name")),
            Map.entry("TOOL_COMPLETED", Set.of("name")),
            Map.entry("TOOL_FAILED", Set.of("name")),
            Map.entry("RULE_EVALUATED", Set.of("input_count", "output_count", "field")),
            Map.entry("EXPLANATION_PUBLISHED", Set.of("public_explanation")),
            Map.entry("STEP_STARTED", Set.of("name")),
            Map.entry("STEP_COMPLETED", Set.of("name")),
            Map.entry("STEP_FAILED", Set.of("name")),
            Map.entry("STEP_WAITING", Set.of("name")),
            Map.entry("PRESENTATION_OBSERVED", Set.of("observed_fragments", "first_offset_ms", "last_offset_ms")),
            Map.entry("REASONING_MIRROR_OBSERVED", Set.of("nonempty", "observed_fragments")));

    /** data 中 INTEGER 类型的键（其余按 TEXT，nonempty 按 BOOLEAN）。 */
    public static final Set<String> INTEGER_DATA_KEYS = Set.of(
            "observed_fragments", "first_offset_ms", "last_offset_ms", "input_count", "output_count");

    /** 设计 v0.8 §6.4：REASONING_OBSERVED 内容层闭集。 */
    public static final Set<String> CONTENT_STATES = Set.of("METADATA_ONLY", "READABLE_SUMMARY");
    public static final Set<String> CONTENT_SOURCES = Set.of("VENDOR_SUMMARY", "CAPTURE_SUMMARY");
    public static final Set<String> CONTENT_KEYS = Set.of(
            "content_source", "content_text", "content_sha256", "content_redaction_version");

    public static final Set<String> RULE_IDS = Set.of(
            "JW_RISK_SUPPORTED", "JW_PRODUCT_RISK_EQUALS", "SAA_NORMALIZE_RISK",
            "SAA_PRODUCT_TYPE_BRANCH", "SAA_FOCUS_AREA_BRANCH", "SAA_RISK_BRANCH");

    public static final Set<String> VALUE_TYPES = Set.of("TEXT", "INTEGER", "DECIMAL", "BOOLEAN");

    public static Set<String> offsetBasisByChannel(String channel) {
        return switch (channel) {
            case "SPRING_MODEL", "JIUWEN_MODEL", "SPRING_PLANNER", "SPRING_TOOL", "JIUWEN_RAIL",
                 "SPRING_RULE", "SPRING_GRAPH", "JIUWEN_WORKFLOW" -> Set.of("INVOCATION_START");
            case "JIUWEN_SOLUTION" -> Set.of("TURN_ADMISSION");
            case "JIUWEN_GATEWAY" -> Set.of("MIRROR_RECEIVE_START");
            default -> Set.of();
        };
    }

    public static final Set<String> ALL_RECORD_KINDS;
    public static final Set<String> ALL_SOURCE_KINDS = KINDS_BY_SOURCE.keySet();

    static {
        Set<String> kinds = new LinkedHashSet<>();
        KINDS_BY_SOURCE.values().forEach(kinds::addAll);
        ALL_RECORD_KINDS = Set.copyOf(kinds);
    }

    public static List<String> channelOrder() {
        return List.of("SPRING_MODEL", "JIUWEN_MODEL", "SPRING_PLANNER", "SPRING_TOOL", "JIUWEN_RAIL",
                "SPRING_RULE", "JIUWEN_WORKFLOW", "SPRING_GRAPH", "JIUWEN_SOLUTION", "JIUWEN_GATEWAY");
    }

    private ProcessVocabulary() {
    }
}
