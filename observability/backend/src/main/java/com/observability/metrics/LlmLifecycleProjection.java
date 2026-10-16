package com.observability.metrics;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Private persisted operands for REL-018; never part of the public metric catalog. */
public final class LlmLifecycleProjection {
    public static final String RAW_CALL_STARTED_METRIC_ID = "__raw_llm_call_started";
    public static final String RAW_CALL_FAILED_METRIC_ID = "__raw_llm_call_failed";
    public static final String RAW_CALL_STARTED_NAME = "llm.call.started";
    public static final String RAW_CALL_FAILED_NAME = "llm.call.failed";
    public static final String MODEL_TAG = "model";
    public static final String ERROR_TYPE_TAG = "error_type";

    private static final Set<String> INTERNAL_METRIC_IDS = Set.of(
            RAW_CALL_STARTED_METRIC_ID, RAW_CALL_FAILED_METRIC_ID);
    private static final Pattern SAFE_DIMENSION = Pattern.compile("[A-Za-z0-9_.:/-]{1,96}");

    private LlmLifecycleProjection() { }

    public static boolean isInternalMetricId(String metricId) {
        return metricId != null && INTERNAL_METRIC_IDS.contains(metricId);
    }

    public static boolean isRawMetricName(String metricName) {
        return RAW_CALL_STARTED_NAME.equals(metricName) || RAW_CALL_FAILED_NAME.equals(metricName);
    }

    public static String metricIdFor(String metricName) {
        return switch (metricName) {
            case RAW_CALL_STARTED_NAME -> RAW_CALL_STARTED_METRIC_ID;
            case RAW_CALL_FAILED_NAME -> RAW_CALL_FAILED_METRIC_ID;
            default -> null;
        };
    }

    public static String canonicalNameFor(String metricId) {
        if (RAW_CALL_STARTED_METRIC_ID.equals(metricId)) return RAW_CALL_STARTED_NAME;
        if (RAW_CALL_FAILED_METRIC_ID.equals(metricId)) return RAW_CALL_FAILED_NAME;
        return null;
    }

    /** Only retain bounded operational dimensions; arbitrary OTLP attributes are discarded. */
    public static Map<String, String> projectTags(String metricName, Map<String, String> attributes) {
        if (attributes == null) return Map.of();
        LinkedHashMap<String, String> tags = new LinkedHashMap<>();
        String model = attributes.get(MODEL_TAG);
        if (safe(model)) tags.put(MODEL_TAG, model);
        if (RAW_CALL_FAILED_NAME.equals(metricName)) {
            String errorType = attributes.get(ERROR_TYPE_TAG);
            if (safe(errorType)) tags.put(ERROR_TYPE_TAG, errorType);
        }
        return Map.copyOf(tags);
    }

    private static boolean safe(String value) {
        return value != null && SAFE_DIMENSION.matcher(value).matches();
    }
}
