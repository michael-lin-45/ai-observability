package com.observability.metrics;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Backend-stable metric query; callers never submit PromQL. */
public record MetricQuery(
        String metricId,
        String canonicalName,
        Instant from,
        Instant to,
        String window,
        Map<String, String> tags,
        String systemKey) {

    public MetricQuery(
            String metricId,
            String canonicalName,
            Instant from,
            Instant to,
            String window,
            Map<String, String> tags) {
        this(metricId, canonicalName, from, to, window, tags, null);
    }

    public MetricQuery {
        Objects.requireNonNull(metricId, "metricId");
        Objects.requireNonNull(canonicalName, "canonicalName");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(window, "window");
        if (metricId.isBlank() || canonicalName.isBlank() || window.isBlank()) {
            throw new IllegalArgumentException("metricId, canonicalName and window must not be blank");
        }
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        tags = tags == null ? Map.of() : Map.copyOf(tags);
        if (systemKey != null && !systemKey.isBlank()
                && !systemKey.matches("[A-Za-z0-9][A-Za-z0-9-]{0,63}")) {
            throw new IllegalArgumentException("systemKey is not a registered identifier");
        }
        if (systemKey != null && systemKey.isBlank()) {
            systemKey = null;
        }
    }

    public MetricQuery withSystemKey(String replacement) {
        return new MetricQuery(metricId, canonicalName, from, to, window, tags, replacement);
    }
}
