package com.observability.metrics;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Storage/query identity for the raw RAG hit samples used by QLT-011.
 *
 * <p>The raw meter is intentionally not a catalog metric: QLT-011 is a derived
 * directory metric and must be calculated as {@code 1 - mean(hit_sample)}.
 * Keeping this identity separate prevents a raw DistributionSummary from being
 * mistaken for the derived metric or from bypassing catalog instrument checks.
 */
public final class RagHitRateProjection {

    public static final String RAW_METRIC_ID = "__RAG_HIT_RATE__";
    public static final String RAW_CANONICAL_NAME = "deepflux.rag.retrieval.hit_rate";
    public static final String DERIVED_METRIC_ID = "QLT-011";
    public static final String DERIVED_CANONICAL_NAME = "ai.agent.rag.retrieval.empty.result.rate";

    private RagHitRateProjection() {
    }

    public static boolean isRawMetric(String metricName) {
        return RAW_CANONICAL_NAME.equals(metricName);
    }

    /** Keep only the bounded collection dimension from the raw RAG meter. */
    public static Map<String, String> projectTags(Map<String, String> attributes) {
        if (attributes == null) {
            return Map.of();
        }
        String collection = attributes.get("collection");
        if (collection == null || collection.isBlank()) {
            return Map.of();
        }
        LinkedHashMap<String, String> tags = new LinkedHashMap<>();
        tags.put("collection", collection);
        return Map.copyOf(tags);
    }
}
