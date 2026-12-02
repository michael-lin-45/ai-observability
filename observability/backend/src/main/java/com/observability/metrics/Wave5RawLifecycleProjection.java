package com.observability.metrics;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Private persisted OTLP counter operands for Wave-5 derived metrics
 * ({@code AGT-019}, {@code REL-003}, {@code REL-006}, {@code BUS-019}, {@code QLT-024}).
 * Never exposed as public catalog metrics.
 */
public final class Wave5RawLifecycleProjection {

    public static final String RAW_SKILL_STARTED_ID = "__raw_skill_started";
    public static final String RAW_SKILL_LOAD_FAILED_ID = "__raw_skill_load_failed";
    public static final String RAW_SKILL_LOAD_ATTEMPT_ID = "__raw_skill_load_attempt";
    public static final String RAW_INTENT_ROUTING_ID = "__raw_intent_routing";
    public static final String RAW_REQUEST_OUTCOME_ID = "__raw_request_outcome";
    public static final String RAW_BUSINESS_RETRIEVAL_ID = "__raw_business_retrieval";
    public static final String RAW_BUSINESS_RETRIEVAL_EMPTY_ID = "__raw_business_retrieval_empty";

    public static final String RAW_SKILL_STARTED_NAME = "ai.skill.execution.started.total";
    public static final String RAW_SKILL_LOAD_FAILED_NAME = "ai.skill.load.failed.total";
    public static final String RAW_SKILL_LOAD_ATTEMPT_NAME = "ai.skill.load.attempt.total";
    public static final String RAW_INTENT_ROUTING_NAME = "ai.intent.routing.total";
    public static final String RAW_REQUEST_OUTCOME_NAME = "ai.request.outcome.total";
    public static final String RAW_BUSINESS_RETRIEVAL_NAME = "ai.business.retrieval.total";
    public static final String RAW_BUSINESS_RETRIEVAL_EMPTY_NAME = "ai.business.retrieval.empty.total";

    /** Closed dependency enumeration allowed for REL-015 external dependency duration. */
    public static final Set<String> ALLOWED_DEPENDENCIES = Set.of(
            "redis", "sqlite", "h2", "rag_vector", "llm_gateway",
            "bank_core", "tool", "http", "mcp", "database");

    /** Mutually exclusive availability outcome whitelist for REL-006. */
    public static final Set<String> ALLOWED_REQUEST_OUTCOMES = Set.of(
            "success", "error", "client_error", "timeout", "rejected", "fallback", "cancelled");

    private static final Set<String> INTERNAL_METRIC_IDS = Set.of(
            RAW_SKILL_STARTED_ID,
            RAW_SKILL_LOAD_FAILED_ID,
            RAW_SKILL_LOAD_ATTEMPT_ID,
            RAW_INTENT_ROUTING_ID,
            RAW_REQUEST_OUTCOME_ID,
            RAW_BUSINESS_RETRIEVAL_ID,
            RAW_BUSINESS_RETRIEVAL_EMPTY_ID);

    private static final Map<String, Set<String>> ALLOWED_TAGS_BY_NAME = Map.of(
            RAW_SKILL_STARTED_NAME, Set.of("skill_name"),
            RAW_SKILL_LOAD_FAILED_NAME, Set.of("skill_name", "error_type"),
            RAW_SKILL_LOAD_ATTEMPT_NAME, Set.of("skill_name", "result", "error_type"),
            RAW_INTENT_ROUTING_NAME, Set.of(
                    "confidence_bucket", "ambiguous", "confidence_threshold_version",
                    "intent", "model", "channel", "modality"),
            RAW_REQUEST_OUTCOME_NAME, Set.of(
                    "outcome", "status_class", "error_type", "endpoint",
                    "intent", "agent_id", "modality"),
            RAW_BUSINESS_RETRIEVAL_NAME, Set.of(
                    "source_type", "business_type", "intent", "channel", "modality"),
            RAW_BUSINESS_RETRIEVAL_EMPTY_NAME, Set.of(
                    "source_type", "business_type", "intent", "channel", "modality"));

    private static final Pattern SAFE_DIMENSION = Pattern.compile("[A-Za-z0-9_.:/-]{1,96}");

    private Wave5RawLifecycleProjection() {
    }

    public static boolean isInternalMetricId(String metricId) {
        return metricId != null && INTERNAL_METRIC_IDS.contains(metricId);
    }

    public static boolean isRawMetricName(String metricName) {
        return metricIdFor(metricName) != null;
    }

    public static String metricIdFor(String metricName) {
        if (metricName == null) {
            return null;
        }
        return switch (metricName) {
            case RAW_SKILL_STARTED_NAME -> RAW_SKILL_STARTED_ID;
            case RAW_SKILL_LOAD_FAILED_NAME -> RAW_SKILL_LOAD_FAILED_ID;
            case RAW_SKILL_LOAD_ATTEMPT_NAME -> RAW_SKILL_LOAD_ATTEMPT_ID;
            case RAW_INTENT_ROUTING_NAME -> RAW_INTENT_ROUTING_ID;
            case RAW_REQUEST_OUTCOME_NAME -> RAW_REQUEST_OUTCOME_ID;
            case RAW_BUSINESS_RETRIEVAL_NAME -> RAW_BUSINESS_RETRIEVAL_ID;
            case RAW_BUSINESS_RETRIEVAL_EMPTY_NAME -> RAW_BUSINESS_RETRIEVAL_EMPTY_ID;
            default -> null;
        };
    }

    public static String canonicalNameFor(String metricId) {
        if (metricId == null) {
            return null;
        }
        return switch (metricId) {
            case RAW_SKILL_STARTED_ID -> RAW_SKILL_STARTED_NAME;
            case RAW_SKILL_LOAD_FAILED_ID -> RAW_SKILL_LOAD_FAILED_NAME;
            case RAW_SKILL_LOAD_ATTEMPT_ID -> RAW_SKILL_LOAD_ATTEMPT_NAME;
            case RAW_INTENT_ROUTING_ID -> RAW_INTENT_ROUTING_NAME;
            case RAW_REQUEST_OUTCOME_ID -> RAW_REQUEST_OUTCOME_NAME;
            case RAW_BUSINESS_RETRIEVAL_ID -> RAW_BUSINESS_RETRIEVAL_NAME;
            case RAW_BUSINESS_RETRIEVAL_EMPTY_ID -> RAW_BUSINESS_RETRIEVAL_EMPTY_NAME;
            default -> null;
        };
    }

    public static Set<String> allowedTagsForMetricId(String metricId) {
        String name = canonicalNameFor(metricId);
        return name == null ? Set.of() : ALLOWED_TAGS_BY_NAME.getOrDefault(name, Set.of());
    }

    /** Retains only bounded allow-listed dimensions for the private raw operand. */
    public static Map<String, String> projectTags(String metricName, Map<String, String> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return Map.of();
        }
        Set<String> allowed = ALLOWED_TAGS_BY_NAME.getOrDefault(metricName, Set.of());
        if (allowed.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, String> tags = new LinkedHashMap<>();
        attributes.forEach((key, value) -> {
            String normalizedKey = normalizeKey(metricName, key);
            if (allowed.contains(normalizedKey) && safe(value)) {
                tags.putIfAbsent(normalizedKey, value);
            }
        });
        return Map.copyOf(tags);
    }

    private static String normalizeKey(String metricName, String key) {
        if (RAW_SKILL_LOAD_ATTEMPT_NAME.equals(metricName) && "outcome".equals(key)) {
            return "result";
        }
        if (RAW_REQUEST_OUTCOME_NAME.equals(metricName) && "result".equals(key)) {
            return "outcome";
        }
        return key;
    }

    private static boolean safe(String value) {
        return value != null && SAFE_DIMENSION.matcher(value).matches();
    }
}
